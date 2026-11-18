// Avisos de toda la app en un solo lugar (components/Notificaciones.jsx, abajo a la derecha), con las mismas reglas en
// todas las pantallas:
//   - éxito e info: se van solos a los 4 segundos, o algo más si el texto es largo (se frenan con el mouse encima);
//   - error y alerta: quedan hasta cerrarlos, porque hay que leerlos.
// Se usan desde cualquier función, sin hooks:
//
//   notificar.exito('Cobro registrado');
//   notificar.error(err.message);
//
// Los errores de un campo (falta el DNI, el monto no es válido) siguen al lado del campo, y los de carga de una pantalla
// ("no se pudo cargar la lista", con Reintentar) siguen en la pantalla: no son avisos.

let mostrar = null;      // lo registra <Notificaciones /> al montarse
const enEspera = [];     // avisos de antes de que se monte
let siguienteId = 1;

export const DURACION_MS = 4000;
const SE_VAN_SOLOS = new Set(['exito', 'info']);
// Unos 20 caracteres por segundo de lectura, entre 4 y 10 segundos
export const duracionPara = (texto) => Math.min(10000, Math.max(DURACION_MS, String(texto).length * 50));

export const registrarNotificaciones = (funcion) => {
  mostrar = funcion;
  if (funcion) enEspera.splice(0).forEach(funcion);
  return () => { if (mostrar === funcion) mostrar = null; };
};

const enviar = (tipo, texto, opciones = {}) => {
  if (texto === null || texto === undefined || String(texto).trim() === '') return null;
  const aviso = {
    id: siguienteId++,
    tipo,
    texto: String(texto),
    titulo: opciones.titulo,
    duracion: opciones.duracion !== undefined ? opciones.duracion : (SE_VAN_SOLOS.has(tipo) ? duracionPara(texto) : null),
  };
  if (mostrar) mostrar(aviso);
  else enEspera.push(aviso);
  return aviso.id;
};

export const notificar = {
  /** Salió bien: se va solo. */
  exito: (texto, opciones) => enviar('exito', texto, opciones),
  /** Algo para saber, sin urgencia: se va solo. */
  info: (texto, opciones) => enviar('info', texto, opciones),
  /** Salió, pero con algo a revisar: queda hasta cerrarlo. */
  alerta: (texto, opciones) => enviar('alerta', texto, opciones),
  /** No salió: queda hasta cerrarlo. */
  error: (texto, opciones) => enviar('error', texto, opciones),
};
