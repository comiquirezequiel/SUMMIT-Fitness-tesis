import { pedirJson as pedir, conJson as json } from './api';

// Débito automático mensual con Mercado Pago (la ficha del socio usa los mismos pedidos por su cuenta).

// Crea la adhesión y la suscripción en Mercado Pago: devuelve el débito con el link de autorización (el QR)
export const adherirDebito = ({ idSocio, idPlan, emailPagador }) =>
  pedir('/debitos', json('POST', { idSocio, idPlan, emailPagador: emailPagador || null }), 'No se pudo crear el débito automático');

// Le pregunta a Mercado Pago cómo está: si el socio ya autorizó y si entró el primer cobro
export const actualizarDebito = (idDebito) =>
  pedir(`/debitos/${idDebito}/sincronizar`, { method: 'POST' }, 'No se pudo consultar a Mercado Pago');
