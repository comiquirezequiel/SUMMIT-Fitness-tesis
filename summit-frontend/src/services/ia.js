// apiFetch: el cliente HTTP central del frontend (services/api.js). Agrega la URL del backend y el token JWT
// de la sesión a cada pedido, y si el backend responde 401 (sesión vencida) vuelve al login.
import { apiFetch } from './api';

// Asistente de IA local (Ollama). Todas las funciones devuelven { ok, datos } o { ok: false, error }.
// Este archivo es la ÚNICA puerta del frontend hacia la API de IA (/api/ia/...): los componentes no
// llaman a fetch directamente. Así, si cambia una ruta del backend, se corrige en un solo lugar.

/**
 * Ejecuta un pedido y lo normaliza a { ok, datos } o { ok: false, error }.
 * Por qué: los componentes no tienen que manejar excepciones ni leer códigos HTTP; solo preguntan "r.ok".
 * - Respuesta 2xx: devuelve el JSON como "datos".
 * - Respuesta de error (400/404/503...): devuelve el mensaje en español que manda el backend en {"error": "..."}.
 * - Falla de red (backend apagado): el fetch lanza una excepción, que se convierte en un mensaje claro.
 */
const llamar = async (pedido, porDefecto) => {
  try {
    const res = await pedido();
    if (res.ok) return { ok: true, datos: await res.json() };
    // .catch(() => ({})): si la respuesta de error no trae JSON, se usa el mensaje por defecto.
    const err = await res.json().catch(() => ({}));
    return { ok: false, error: err.error || porDefecto };
  } catch {
    return { ok: false, error: 'No hay conexión con el servidor' };
  }
};

// Se consulta una sola vez por sesión del navegador (si Ollama se levanta después, alcanza con recargar)
// "estadoCacheado" guarda la PROMESA (no el resultado): si varios componentes piden el estado al mismo tiempo,
// todos esperan la misma consulta en lugar de mandar una cada uno.
let estadoCacheado = null;
export const estadoIa = () => {
  if (!estadoCacheado) {
    estadoCacheado = llamar(() => apiFetch('/ia/estado'), 'No se pudo consultar el asistente')
      // Si la consulta falla, se responde como "no disponible" con el motivo, para que los botones lo expliquen.
      .then(r => (r.ok ? r.datos : { disponible: false, motivo: r.error }));
  }
  return estadoCacheado;
};

// La lectura de un certificado es en dos etapas: el backend responde enseguida y la completa en segundo plano.
// - PARCIAL: el OCR ya leyó los datos críticos (paciente, DNI, matrícula, fecha y apto); falta el médico, las
//   patologías y las indicaciones (las lee un modelo de texto en ~10 s).
// - LEYENDO: el OCR no alcanzó (letra a mano, foto mala) y el modelo con visión lee todo (~1 minuto sin placa de video).
// - COMPLETA o ERROR: terminó.
// Se pregunta cada pocos segundos cómo sigue. alAvanzar(lectura) se llama con la lectura PARCIAL, para mostrar
// los datos críticos sin esperar al resto. Se devuelve { ok, datos } con la lectura COMPLETA, o { ok: false, error }.
// PARCIAL se completa en ~10 s: se pregunta seguido. LEYENDO tarda más de un minuto: se pregunta más espaciado.
const ESPERA_PARCIAL = 1500;
const ESPERA_LEYENDO = 3000;
const ESPERA_MAXIMA = 10 * 60 * 1000;   // 10 minutos: después se da por perdida
const seguirLectura = async (primera, alAvanzar) => {
  let r = primera;
  const limite = Date.now() + ESPERA_MAXIMA;
  while (r.ok && (r.datos.estado === 'PARCIAL' || r.datos.estado === 'LEYENDO')) {
    if (r.datos.estado === 'PARCIAL') alAvanzar?.(r.datos);
    if (Date.now() > limite) return { ok: false, error: 'La lectura tardó demasiado: probá de nuevo' };
    const espera = r.datos.estado === 'PARCIAL' ? ESPERA_PARCIAL : ESPERA_LEYENDO;
    await new Promise(listo => setTimeout(listo, espera));
    const id = r.datos.idLectura;
    r = await llamar(() => apiFetch(`/ia/lecturas/${id}`), 'No se pudo seguir la lectura del certificado');
  }
  if (r.ok && r.datos.estado === 'ERROR') return { ok: false, error: r.datos.error || 'No se pudo leer el certificado' };
  return r;
};

// Lee un certificado ANTES de subirlo: no guarda nada. Con el DNI del socio avisa si el certificado es de otra persona
// FormData = el formato de los formularios con archivos (multipart/form-data). apiFetch detecta que el cuerpo
// es FormData y NO le pone "Content-Type: application/json" (el navegador arma el encabezado correcto).
export const analizarArchivo = async (archivo, dni, alAvanzar) => {
  const datos = new FormData();
  datos.append('archivo', archivo);
  if (dni) datos.append('dni', dni);
  const r = await llamar(() => apiFetch('/ia/certificados/analizar', { method: 'POST', body: datos }), 'No se pudo analizar el certificado');
  return seguirLectura(r, alAvanzar);
};

// Lee un certificado que ya está guardado en la ficha del socio (el backend lo busca en el disco).
export const analizarCertificado = async (idSocio, idCertificado, alAvanzar) => {
  const r = await llamar(() => apiFetch(`/ia/socios/${idSocio}/certificados/${idCertificado}/analizar`, { method: 'POST' }),
    'No se pudo analizar el certificado');
  return seguirLectura(r, alAvanzar);
};

// Guarda en el certificado lo que confirmó el personal
// Es el paso de "supervisión humana": la IA nunca guarda sola; esto se llama desde el botón "Guardar en la ficha".
// PATCH /api/socios/{id}/certificados/{id} → solo ADMIN y RECEPCION (lo controla el backend).
export const guardarObservaciones = (idSocio, idCertificado, observacionesPatologias, resumenIa) =>
  llamar(() => apiFetch(`/socios/${idSocio}/certificados/${idCertificado}`, {
    method: 'PATCH', body: JSON.stringify({ observacionesPatologias, resumenIa }),
  }), 'No se pudo guardar la ficha médica');
