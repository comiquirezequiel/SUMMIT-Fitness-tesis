import { API_URL } from './config';
import { cerrarSesion, marcarCambioDePasswordPendiente } from './auth';

const PANTALLA_CAMBIAR_PASSWORD = '/cambiar-password';

// jwt es un estandar que se utiliza para transportar informacion de manera segura entre el cliente y servidor
// el token JWT es la llave de la sesion del personal que mantiene la sesion abierta, sin necesidad de guardar el estado en el servidor:
// el token se crea cuando el usuario y contrasena es correcta, encapsulando su correo, su rol y dandole 24hs de sesion maximas.
// esta portegido con una firma de seguridad utilizando el algoritmo criptografico HS512 mediante una clave secreta con al menod 48 caracteres
// esta se guarda en la memoria local del  navegador y lo adjunta en el encabezado Authorization: Bearer de cada solicitud enviada al backend.
// Cuánto se espera una respuesta antes de darla por perdida. Leer un certificado (OCR e IA), subir un archivo o cobrar
// con tarjeta (Mercado Pago) tardan más que el resto
const ESPERA_COMUN = 30_000;
const ESPERA_AL_GUARDAR = 60_000;   // un guardado puede hablar con Mercado Pago (baja de un débito, precio de un plan)
const ESPERA_LARGA = 120_000;
const esLargo = (path, options) => options.body instanceof FormData || path.startsWith('/ia/') || path.startsWith('/pagos/tarjeta')
  || path.startsWith('/debitos') || path.startsWith('/facturacion');
// Pedidos que registran plata: si se cortan, no se sabe si llegaron
const registraUnCobro = (path, options) => (options.method || 'GET').toUpperCase() === 'POST'
  && (path === '/pagos' || path.startsWith('/pagos/tarjeta'));

/**
 * No hubo respuesta del servidor: se cortó la conexión o tardó demasiado. Es un TypeError, como el de fetch, para que
 * esErrorDeConexion (utils/conexion.js) lo siga reconociendo; su mensaje ya está escrito para mostrarlo en pantalla.
 */
export class ErrorDeRed extends TypeError {
  constructor(mensaje, tardoDemasiado) {
    super(mensaje);
    this.name = 'ErrorDeRed';
    this.tardoDemasiado = tardoDemasiado;
  }
}

// fetch con tiempo máximo. Si no hay respuesta, lanza un ErrorDeRed con un mensaje claro en lugar de "Failed to fetch"
// (y el botón de la pantalla deja de decir "Procesando…" para siempre)
const pedir = async (path, options) => {
  const lectura = (options.method || 'GET').toUpperCase() === 'GET';
  const espera = options.tiempoMaximo || (esLargo(path, options) ? ESPERA_LARGA : lectura ? ESPERA_COMUN : ESPERA_AL_GUARDAR);
  const control = new AbortController();
  const reloj = setTimeout(() => control.abort(), espera);
  // Si quien llama trae su propia señal para cancelar, se respeta
  options.signal?.addEventListener('abort', () => control.abort(), { once: true });
  try {
    const { tiempoMaximo: _sinUso, ...resto } = options;
    return await fetch(`${API_URL}${path}`, { ...resto, signal: control.signal });
  } catch (error) {
    if (options.signal?.aborted) throw error;   // lo canceló la pantalla: no es un problema de red
    const tardo = error?.name === 'AbortError';
    if (!tardo && !(error instanceof TypeError)) throw error;
    const incierto = registraUnCobro(path, options)
      ? ' No se sabe si el cobro quedó registrado: revisá los cobros del socio antes de volver a intentar.'
      : '';
    throw new ErrorDeRed((tardo
      ? 'El servidor tardó demasiado en responder.'
      : 'No se pudo conectar con el servidor: revisá la conexión.')
      + (incierto || ' Volvé a intentar en un momento.'), tardo);
  } finally {
    clearTimeout(reloj);
  }
};

/**
 * fetch hacia el backend de Spring Boot.
 * - Agrega el token JWT (salvo en /auth/*) y el Content-Type JSON cuando hay body.
 *   Con FormData (subida de archivos) el navegador arma el Content-Type multipart.
 * - Si el backend responde 401 (sesión vencida o inválida), vuelve al login.
 * - Si responde 403 CAMBIAR_PASSWORD (entró con una contraseña temporal), lleva a la pantalla para cambiarla.
 * - Si no hay respuesta (sin conexión, o pasó el tiempo máximo), lanza un ErrorDeRed con el mensaje para mostrar.
 * Devuelve la Response igual que fetch: cada pantalla sigue usando response.ok y response.json().
 */
/**
 * Consulta que queda abierta hasta que el backend tiene algo nuevo o pasan esperaS() segundos (long polling), y vuelve a
 * preguntar enseguida: el panel se entera al instante sin preguntar a cada rato. Solo con la pestaña visible: al
 * ocultarse corta la consulta abierta (el navegador tiene pocas conexiones por servidor y las necesita el resto del
 * panel) y retoma al volver. ruta() arma cada consulta; alRespuesta(datos) recibe cada respuesta; pausaMs() es cuánto
 * esperar antes de la próxima (0: enseguida). Devuelve la función que la detiene.
 */
export const consultarSinParar = ({ ruta, esperaS, alRespuesta, pausaMs = () => 0 }) => {
  let vigente = true;
  let temporizador;
  let control = null;

  const vuelta = async () => {
    let pausa = 500; // pestaña oculta: se vuelve a mirar en un rato, sin consultar
    if (document.visibilityState === 'visible') {
      control = new AbortController();
      try {
        const res = await apiFetch(ruta(), { tiempoMaximo: (esperaS() + 10) * 1000, signal: control.signal });
        if (!vigente) return;
        pausa = 1000; // un error (o un 429): no insistir enseguida
        if (res.ok) {
          alRespuesta(await res.json());
          pausa = pausaMs();
        }
      } catch {
        pausa = 1000; // sin conexión, o se cortó al ocultarse la pestaña
      } finally {
        control = null;
      }
    }
    if (vigente) temporizador = setTimeout(vuelta, pausa);
  };
  const alCambiarVisibilidad = () => {
    if (document.visibilityState === 'hidden') control?.abort();
    else if (!control) {
      clearTimeout(temporizador);
      temporizador = setTimeout(vuelta, 0); // al volver, sin esperar el medio segundo
    }
  };
  document.addEventListener('visibilitychange', alCambiarVisibilidad);
  vuelta();
  return () => {
    vigente = false;
    clearTimeout(temporizador);
    control?.abort();
    document.removeEventListener('visibilitychange', alCambiarVisibilidad);
  };
};

export const apiFetch = async (path, options = {}) => {
  // Cambiar la propia contraseña es el único /auth que va con el token: para él, un 401 es una sesión vencida
  const esAuth = path.startsWith('/auth/') && path !== '/auth/password' && path !== '/auth/logout';

  const headers = { ...(options.headers || {}) };
  const token = localStorage.getItem('token');
  if (token && !esAuth) headers['Authorization'] = `Bearer ${token}`;
  if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await pedir(path, { ...options, headers });

  // En /auth/login un 401 significa "credenciales inválidas", no "sesión vencida"
  if (response.status === 401 && !esAuth) {
    cerrarSesion('expirada');
  }

  if (response.status === 403 && window.location.pathname !== PANTALLA_CAMBIAR_PASSWORD) {
    const datos = await response.clone().json().catch(() => null);
    if (datos?.codigo === 'CAMBIAR_PASSWORD') {
      marcarCambioDePasswordPendiente();
      window.location.href = PANTALLA_CAMBIAR_PASSWORD;
    }
  }
  return response;
};

/**
 * Pedido JSON con apiFetch: devuelve los datos (null en un 204) o lanza un Error con el mensaje del backend (y su
 * status), para las pantallas que solo necesitan "anduvo o qué falló".
 */
export const pedirJson = async (ruta, opciones = {}, mensajeError = 'No se pudo completar la operación') => {
  const res = await apiFetch(ruta, opciones);
  if (res.status === 204) return null;
  const datos = await res.json().catch(() => ({}));
  if (!res.ok) {
    const detalle = datos.detalles ? Object.values(datos.detalles).join(' · ') : '';
    const error = new Error(detalle || datos.error || (res.status === 403 ? 'No tenés permiso para hacer esto' : mensajeError));
    error.status = res.status;
    error.codigo = datos.codigo;
    throw error;
  }
  return datos;
};

/** Opciones de un pedido con cuerpo JSON. */
export const conJson = (metodo, cuerpo) => ({ method: metodo, body: JSON.stringify(cuerpo) });
