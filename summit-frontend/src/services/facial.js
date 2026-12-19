import { useEffect, useRef, useState } from 'react';
import { apiFetch, conJson, consultarSinParar, pedirJson } from './api';

// La consulta queda abierta hasta 25 s y el backend contesta apenas la cámara reconoce a alguien o cambia su estado:
// la ficha aparece al instante. Con el ingreso facial apagado se pregunta cada tanto por si lo prenden. Con la pestaña
// oculta no se pregunta.
const ESPERA_S = 25;
const CADA_MS_APAGADO = 30_000;

/**
 * Lo que reconoce la cámara (summit-facial): llama a alEvento con cada evento nuevo ({ tipo: 'INGRESO', datos: ficha };
 * si no reconoce a alguien, no hay evento) y devuelve el estado de la cámara: null si el ingreso facial está
 * apagado en el backend; si no, { conectada, fase, mensaje, encendida, boton }. encendida: lo que eligió recepción con el
 * botón; boton: PRENDIDA, PRENDIENDO, APAGANDO, APAGADA, SIN_CAMARA, SIN_SERVICIO, PRESTADA, ALTA o FALLA.
 * Al abrir la pantalla no trae eventos viejos: solo lo que pasa de ahí en adelante.
 */
export const useEventosFaciales = (alEvento) => {
  const [camara, setCamara] = useState(null);
  const alEventoRef = useRef(alEvento);
  alEventoRef.current = alEvento;

  useEffect(() => {
    let desde = -1;
    let sesion = null; // cambia si el backend se reinició: se empieza a contar de nuevo
    // null = todavía no se sabe (por ejemplo, la pestaña estaba oculta al abrirse). Solo con la respuesta "apagado" se
    // espera más entre consultas
    let habilitado = null;
    const espera = () => (desde < 0 ? 0 : ESPERA_S);

    return consultarSinParar({
      // La primera (desde=-1) contesta enseguida con el número desde el que seguir; las demás quedan esperando
      ruta: () => `/facial/eventos?desde=${desde}&espera=${espera()}`,
      esperaS: espera,
      pausaMs: () => (habilitado === false ? CADA_MS_APAGADO : 0),
      alRespuesta: (datos) => {
        habilitado = Boolean(datos.habilitado);
        if (!habilitado) {
          setCamara(null);
          return;
        }
        if (sesion === datos.sesion) {
          datos.eventos.forEach(e => alEventoRef.current?.(e));
        }
        sesion = datos.sesion;
        desde = datos.seq;
        setCamara(datos.camara);
      },
    });
  }, []);

  return camara;
};

// ---- Alta facial con la cámara de recepción ----
// La cámara la tiene el servicio summit-facial y los vectores los calcula él: el panel no la abre, le deja un pedido y
// va mostrando cómo sigue. (Para la foto del socio, en cambio, el servicio le presta la cámara al navegador.)

/** Estado de la cámara de recepción: null si el ingreso facial está apagado; si no, { conectada, fase, mensaje, boton... }. */
export const estadoCamara = async () => {
  try {
    const res = await apiFetch('/facial/eventos?desde=-1', { tiempoMaximo: 5000 });
    if (!res.ok) return null;
    const datos = await res.json();
    return datos.habilitado ? datos.camara : null;
  } catch {
    return null;
  }
};

/**
 * El botón de la cámara: la apaga (el servicio la suelta y deja de reconocer) o la vuelve a prender. Devuelve
 * { camara, aviso }: aviso, si hay algo que recepción tiene que saber (por ejemplo, el programa no está corriendo).
 */
export const encenderCamara = (encendida) =>
  pedirJson('/facial/camara', conJson('POST', { encendida }), encendida ? 'No se pudo prender la cámara' : 'No se pudo apagar la cámara');

/** La cámara está andando y reconociendo (ni apagada, ni prendiéndose, ni sin imagen). */
export const camaraPrendida = (camara) => camara?.boton === 'PRENDIDA';

/**
 * La ventana "Foto del socio" pide prestada la cámara de recepción: el servicio del ingreso facial la suelta (deja de
 * reconocer un momento) y el navegador la abre, así se ve en vivo. Hay que renovarlo cada 20 segundos mientras la
 * ventana sigue abierta (si no, vence solo al minuto) y devolverla al cerrarla.
 */
export const prestarCamara = () =>
  pedirJson('/facial/camara/prestamo', { method: 'POST' }, 'No se pudo pedir la cámara al reconocimiento facial');

export const devolverCamara = () => apiFetch('/facial/camara/prestamo', { method: 'DELETE' });

/** El servicio ya soltó la cámara (o no la tiene): el navegador la puede abrir. */
export const camaraLibre = (camara) => !camara?.conectada || camara.fase === 'APAGADA';

/**
 * De un socio o de un profesor (idSocio es su idUsuario): { habilitado, camaraDisponible, camaraApagada, motivoSinCamara,
 *   enrolado, capturasAlta, recientes, consentimiento, consentimientoRegistradoPor, altaDesactualizada,
 *   capturasRenovadas, ultimaRenovacion }
 *   (altaDesactualizada: tiene un alta del reconocimiento anterior, que la cámara ya no usa; capturasRenovadas: cuántas
 *   capturas del alta se renovaron solas con lecturas de sus ingresos, y ultimaRenovacion cuándo).
 * camaraDisponible: se puede pedir el alta (también con la cámara apagada: se prende solo para eso). Si no, motivoSinCamara
 * dice por qué.
 */
export const estadoFacialSocio = (idSocio) =>
  pedirJson(`/facial/socios/${idSocio}`, {}, 'No se pudo leer el ingreso facial del socio');

/**
 * Si se puede hacer un alta facial ahora, antes de que la persona exista (la pantalla "Nuevo socio"): { habilitado,
 * camaraDisponible, camaraApagada, motivoSinCamara }, con el mismo sentido que en estadoFacialSocio. null si no se pudo
 * preguntar.
 */
export const disponibilidadFacial = async () => {
  try {
    const res = await apiFetch('/facial/disponibilidad', { tiempoMaximo: 5000 });
    return res.ok ? await res.json() : null;
  } catch {
    return null;
  }
};

/**
 * Le deja a la cámara el pedido del alta. Devuelve el pedido para seguirlo con usePedidoCamara; al terminar bien trae
 * resultado, aviso (la cara se parece a la de otra persona enrolada) y conFoto (la mejor captura quedó como foto).
 */
export const pedirAltaFacial = (idSocio, consentimiento, usarComoFoto) =>
  pedirJson(`/facial/socios/${idSocio}/alta`, conJson('POST', { consentimiento, usarComoFoto }),
    'No se pudo empezar el alta facial');

/** Cancela un pedido a la cámara (la cámara vuelve a reconocer). No falla: si ya terminó, no pasa nada. */
export const cancelarPedidoCamara = (id) =>
  apiFetch(`/facial/pedidos/${id}`, { method: 'DELETE' }).catch(() => {});

export const borrarDatosFaciales = (idSocio) =>
  pedirJson(`/facial/socios/${idSocio}`, { method: 'DELETE' }, 'No se pudieron borrar los datos faciales');

const TERMINADOS = ['LISTO', 'ERROR', 'CANCELADO'];
export const pedidoTerminado = (pedido) => Boolean(pedido) && TERMINADOS.includes(pedido.estado);

/**
 * Sigue un pedido a la cámara (alta facial) hasta que termina: devuelve { pedido, seguir, cancelar, limpiar }.
 * seguir(pedido) empieza a preguntar cada medio segundo; alTerminar(pedido) se llama una vez, con LISTO, ERROR o
 * CANCELADO. Si la pantalla se cierra en medio de un pedido, se cancela: la cámara vuelve a reconocer.
 */
export const usePedidoCamara = (alTerminar) => {
  const [pedido, setPedido] = useState(null);
  const reloj = useRef(null);
  const activo = useRef(null); // id del pedido en curso
  const alTerminarRef = useRef(alTerminar);
  alTerminarRef.current = alTerminar;

  useEffect(() => () => {
    clearTimeout(reloj.current);
    if (activo.current) cancelarPedidoCamara(activo.current);
  }, []);

  const terminar = (p) => {
    activo.current = null;
    setPedido(p);
    alTerminarRef.current?.(p);
  };

  const seguir = (inicial) => {
    clearTimeout(reloj.current);
    activo.current = inicial.id;
    setPedido(inicial);
    const consultar = async () => {
      if (activo.current !== inicial.id) return;
      try {
        const p = await pedirJson(`/facial/pedidos/${inicial.id}`, {}, 'Se perdió el pedido a la cámara');
        if (activo.current !== inicial.id) return;
        if (pedidoTerminado(p)) return terminar(p);
        setPedido(p);
      } catch (e) {
        return terminar({ ...inicial, estado: 'ERROR', mensaje: e.message });
      }
      reloj.current = setTimeout(consultar, 500);
    };
    reloj.current = setTimeout(consultar, 500);
  };

  const cancelar = async () => {
    clearTimeout(reloj.current);
    const id = activo.current;
    activo.current = null;
    setPedido(null);
    if (id) await cancelarPedidoCamara(id);
  };

  const limpiar = () => {
    clearTimeout(reloj.current);
    activo.current = null;
    setPedido(null);
  };

  return { pedido, seguir, cancelar, limpiar };
};
