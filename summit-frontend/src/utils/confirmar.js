// Confirmaciones y avisos con una ventana propia (components/Confirmar.jsx) en lugar de window.confirm, window.prompt y
// window.alert: con el estilo de la app, modo oscuro, el botón de una acción destructiva en rojo y el foco inicial en
// "Cancelar". Se usan desde cualquier función, sin hooks:
//
//   if (!await confirmar('¿Dar de baja a Juan?')) return;
//   const motivo = await pedirTexto('¿Anular el cobro?', { etiqueta: 'Motivo' });   // null si canceló
//   await avisar('El precio se guardó, pero...');

let mostrar = null;      // lo registra <Confirmaciones /> al montarse
const enEspera = [];     // pedidos hechos antes de que se monte

export const registrarConfirmaciones = (funcion) => {
  mostrar = funcion;
  if (funcion) enEspera.splice(0).forEach(funcion);
  return () => { if (mostrar === funcion) mostrar = null; };
};

const pedir = (pedido) => new Promise((resolver) => {
  const completo = { ...pedido, resolver };
  if (mostrar) mostrar(completo);
  else enEspera.push(completo);
});

// Acciones que no se deshacen (o cuestan deshacer): el botón de confirmar va en rojo
const DESTRUCTIVA = /\b(baja|borrar|eliminar|rechazar|quitar|desactivar|anular|cancelar|descartan|pierden)\b/i;

// El botón dice lo que hace ("Dar de baja", "Quitar foto"), no "Confirmar": en recepción, con apuro, un "Confirmar" o
// un "Cancelar" a secas se leen al revés (sobre todo si la pregunta es "¿Cancelar la reserva?"). En desarrollo avisa
// en la consola si alguna confirmación nueva viene sin el verbo.
const conVerbo = (pedido) => {
  if (!pedido.confirmar && import.meta.env?.DEV) console.warn('confirmar() sin el verbo del botón (opción "confirmar"):', pedido.mensaje);
  // Si la pregunta habla de cancelar algo, el botón que cierra no puede decir también "Cancelar"
  const cancelar = pedido.cancelar || (/\bcancelar\b/i.test(pedido.mensaje) ? 'Volver' : undefined);
  return { ...pedido, cancelar };
};

/** Pregunta de sí o no. Devuelve true si confirmó. opciones: { titulo, confirmar (el verbo del botón), cancelar, peligro }. */
export const confirmar = (mensaje, opciones = {}) =>
  pedir(conVerbo({ tipo: 'confirmar', mensaje, peligro: DESTRUCTIVA.test(mensaje), ...opciones }));

/** Pide un texto (por ejemplo, un motivo). Devuelve el texto, o null si canceló. opciones: { etiqueta, minimo, confirmar, ... }. */
export const pedirTexto = (mensaje, opciones = {}) =>
  pedir(conVerbo({ tipo: 'texto', mensaje, peligro: DESTRUCTIVA.test(mensaje), ...opciones }));

/** Un aviso que hay que leer: se cierra con "Entendido". */
export const avisar = (mensaje, opciones = {}) => pedir({ tipo: 'aviso', mensaje, ...opciones });
