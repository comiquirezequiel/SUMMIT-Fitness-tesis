// apiFetch: el cliente HTTP central del frontend (services/api.js). Agrega la URL del backend y el token JWT
// de la sesión a cada pedido, y si el backend responde 401 (sesión vencida) vuelve al login.
import { useSyncExternalStore } from 'react';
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
    if (res.status === 204) return { ok: true, datos: null };
    if (res.ok) return { ok: true, datos: await res.json() };
    // .catch(() => ({})): si la respuesta de error no trae JSON, se usa el mensaje por defecto.
    const err = await res.json().catch(() => ({}));
    return { ok: false, error: err.error || porDefecto, status: res.status };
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
const seguirLectura = async (primera, alAvanzar, seguirActivo = () => true) => {
  let r = primera;
  const limite = Date.now() + ESPERA_MAXIMA;
  while (r.ok && (r.datos.estado === 'PARCIAL' || r.datos.estado === 'LEYENDO')) {
    if (!seguirActivo()) return { cancelada: true };
    if (r.datos.estado === 'PARCIAL') alAvanzar?.(r.datos);
    if (Date.now() > limite) return { ok: false, error: 'La lectura tardó demasiado: probá de nuevo' };
    const espera = r.datos.estado === 'PARCIAL' ? ESPERA_PARCIAL : ESPERA_LEYENDO;
    await new Promise(listo => setTimeout(listo, espera));
    if (!seguirActivo()) return { cancelada: true };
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

// ===================================================================================================================
// Seguimiento persistente de análisis de certificados ya guardados (navegación entre pantallas + recarga con F5)
// ===================================================================================================================
// El backend mantiene cada lectura en memoria 30 minutos (VIDA_LECTURA en AsistenteIaService). Acá guardamos el mapa
// por idCertificado en memoria y en sessionStorage: si el usuario navega a otra ruta o aprieta F5, el polling sigue
// solo en segundo plano y al terminar avisa en la barra superior (components/AvisoAnalisisIa.jsx).

export const CLAVE_STORAGE_IA = 'summit_lecturas_ia';
const VIDA_STORAGE_MS = 30 * 60 * 1000;

let lecturasMapa = {};
const oyentesEstado = new Set();
const oyentesAviso = new Set();
const seguimientosActivos = new Map(); // claveCert -> token numérico para cancelar si se descarta o reinicia
const abortosActivos = new Map(); // claveCert -> AbortController del POST inicial por si se cancela antes de recibir idLectura
let hidratado = false;
let seqAviso = 1;

const guardarEnStorage = () => {
  try {
    if (typeof sessionStorage === 'undefined') return;
    if (Object.keys(lecturasMapa).length === 0) sessionStorage.removeItem(CLAVE_STORAGE_IA);
    else sessionStorage.setItem(CLAVE_STORAGE_IA, JSON.stringify(lecturasMapa));
  } catch {
    // sessionStorage deshabilitado o lleno: sigue funcionando en memoria
  }
};

const emitirCambio = () => {
  guardarEnStorage();
  oyentesEstado.forEach(fn => fn());
};

const emitirFinalizado = (entrada, ok) => {
  const evento = {
    seq: seqAviso++,
    idCertificado: entrada.idCertificado,
    idSocio: entrada.idSocio,
    nombreSocio: entrada.nombreSocio || '',
    rutaOrigen: entrada.rutaOrigen || '/socios/aptos',
    ok,
  };
  oyentesAviso.forEach(fn => fn(evento));
};

const fijarEntrada = (clave, cambios) => {
  const actual = lecturasMapa[clave];
  if (!actual && !cambios) return;
  lecturasMapa = { ...lecturasMapa, [clave]: { ...actual, ...cambios } };
  emitirCambio();
};

const completarSeguimiento = async (clave, token, primeraRespuesta) => {
  const vigente = () => seguimientosActivos.get(clave) === token;
  if (!primeraRespuesta.ok) {
    if (!vigente()) return;
    seguimientosActivos.delete(clave);
    // Si tras un F5 el idLectura ya había expirado en el backend (404), limpiamos sin dejar un error viejo trabado
    if (primeraRespuesta.status === 404 && lecturasMapa[clave]?.reanudado) {
      const { [clave]: _omitido, ...resto } = lecturasMapa;
      lecturasMapa = resto;
      emitirCambio();
      return;
    }
    fijarEntrada(clave, { analizando: false, analisis: null, error: primeraRespuesta.error, reanudado: false });
    emitirFinalizado(lecturasMapa[clave], false);
    return;
  }

  const idLectura = primeraRespuesta.datos?.idLectura || lecturasMapa[clave]?.idLectura || null;
  if (idLectura && lecturasMapa[clave]?.idLectura !== idLectura) {
    fijarEntrada(clave, { idLectura });
  }

  const final = await seguirLectura(
    primeraRespuesta,
    (parcial) => {
      if (!vigente()) return;
      fijarEntrada(clave, {
        idLectura: parcial.idLectura || idLectura,
        analisis: { datos: parcial, patologias: parcial.observacionesSugeridas || '' },
      });
    },
    vigente,
  );

  if (!vigente() || final?.cancelada) return;
  seguimientosActivos.delete(clave);

  if (final.ok) {
    const entradaPrevia = lecturasMapa[clave];
    // Si el usuario ya había empezado a editar las patologías durante PARCIAL, no se las pisamos salvo que estuvieran vacías
    const patologiasPrevias = entradaPrevia?.analisis?.datos?.estado === 'PARCIAL' ? entradaPrevia.analisis.patologias : '';
    fijarEntrada(clave, {
      analizando: false,
      reanudado: false,
      error: '',
      analisis: {
        datos: final.datos,
        patologias: patologiasPrevias || final.datos.observacionesSugeridas || '',
      },
    });
    emitirFinalizado(lecturasMapa[clave], true);
  } else {
    fijarEntrada(clave, { analizando: false, reanudado: false, analisis: null, error: final.error });
    emitirFinalizado(lecturasMapa[clave], false);
  }
};

export const hidratarLecturasIa = () => {
  if (hidratado) return;
  hidratado = true;
  try {
    if (typeof sessionStorage === 'undefined') return;
    const crudo = sessionStorage.getItem(CLAVE_STORAGE_IA);
    if (!crudo) return;
    const guardado = JSON.parse(crudo);
    if (!guardado || typeof guardado !== 'object') return;
    const ahora = Date.now();
    const limpio = {};
    const aReanudar = [];

    for (const [clave, item] of Object.entries(guardado)) {
      if (!item || typeof item !== 'object') continue;
      if (!item.iniciadoEn || ahora - item.iniciadoEn > VIDA_STORAGE_MS) continue;
      if (item.analizando) {
        if (!item.idLectura) continue; // se recargó antes de recibir idLectura del POST inicial
        limpio[clave] = { ...item, reanudado: true };
        aReanudar.push(clave);
      } else if (item.analisis || item.error) {
        limpio[clave] = item;
      }
    }

    lecturasMapa = limpio;
    guardarEnStorage();

    for (const clave of aReanudar) {
      const item = lecturasMapa[clave];
      const token = (seguimientosActivos.get(clave) || 0) + 1;
      seguimientosActivos.set(clave, token);
      llamar(() => apiFetch(`/ia/lecturas/${item.idLectura}`), 'No se pudo retomar la lectura del certificado')
        .then(r => completarSeguimiento(clave, token, r));
    }
  } catch {
    lecturasMapa = {};
  }
};

export const suscribirLecturasIa = (oyente) => {
  hidratarLecturasIa();
  oyentesEstado.add(oyente);
  return () => oyentesEstado.delete(oyente);
};

export const obtenerMapaLecturasIa = () => {
  hidratarLecturasIa();
  return lecturasMapa;
};

export const suscribirAvisosIa = (oyente) => {
  hidratarLecturasIa();
  oyentesAviso.add(oyente);
  return () => oyentesAviso.delete(oyente);
};

export const iniciarAnalisisCertificado = async (idSocio, idCertificado, meta = {}) => {
  hidratarLecturasIa();
  const clave = String(idCertificado);
  if (lecturasMapa[clave]?.analizando) return;

  const token = (seguimientosActivos.get(clave) || 0) + 1;
  seguimientosActivos.set(clave, token);

  lecturasMapa = {
    ...lecturasMapa,
    [clave]: {
      idCertificado,
      idSocio,
      nombreSocio: meta.nombreSocio || '',
      rutaOrigen: meta.rutaOrigen || '/socios/aptos',
      idLectura: null,
      iniciadoEn: Date.now(),
      analizando: true,
      reanudado: false,
      analisis: null,
      error: '',
    },
  };
  emitirCambio();

  const control = new AbortController();
  abortosActivos.set(clave, control);
  const primera = await llamar(
    () => apiFetch(`/ia/socios/${idSocio}/certificados/${idCertificado}/analizar`, { method: 'POST', signal: control.signal }),
    'No se pudo analizar el certificado',
  );
  abortosActivos.delete(clave);
  if (seguimientosActivos.get(clave) !== token) {
    if (primera.ok && primera.datos?.idLectura) {
      apiFetch(`/ia/lecturas/${primera.datos.idLectura}`, { method: 'DELETE' }).catch(() => {});
    }
    return;
  }
  await completarSeguimiento(clave, token, primera);
};

export const actualizarPatologiasLectura = (idCertificado, patologias) => {
  const clave = String(idCertificado);
  const actual = lecturasMapa[clave];
  if (!actual?.analisis) return;
  fijarEntrada(clave, { analisis: { ...actual.analisis, patologias } });
};

export const limpiarLecturaCertificado = (idCertificado) => {
  const clave = String(idCertificado);
  abortosActivos.get(clave)?.abort();
  abortosActivos.delete(clave);
  seguimientosActivos.set(clave, (seguimientosActivos.get(clave) || 0) + 1);
  seguimientosActivos.delete(clave);
  if (!lecturasMapa[clave]) return;
  const { [clave]: _omitido, ...resto } = lecturasMapa;
  lecturasMapa = resto;
  emitirCambio();
};

/**
 * Cancela el análisis en curso de un certificado: frena el seguimiento local, limpia sessionStorage
 * y llama a DELETE /api/ia/lecturas/{idLectura} para interrumpir el hilo de escaneo y descargar el modelo de RAM.
 */
export const cancelarAnalisisCertificado = async (idCertificado) => {
  hidratarLecturasIa();
  const clave = String(idCertificado);
  const idLectura = lecturasMapa[clave]?.idLectura || null;
  limpiarLecturaCertificado(idCertificado);
  if (idLectura) {
    await apiFetch(`/ia/lecturas/${idLectura}`, { method: 'DELETE' }).catch(() => {});
  }
};

/** Cancela todos los análisis de IA actualmente en curso (se invoca desde el botón de hover en "IA"). */
export const cancelarAnalisisActivos = async () => {
  hidratarLecturasIa();
  const activas = Object.values(lecturasMapa).filter(item => item.analizando);
  await Promise.all(activas.map(item => cancelarAnalisisCertificado(item.idCertificado)));
};

/** Solo para tests unitarios: reinicia el estado en memoria y la marca de hidratación. */
export const _reiniciarStoreLecturasIaParaTests = () => {
  abortosActivos.forEach(c => c.abort());
  abortosActivos.clear();
  seguimientosActivos.clear();
  lecturasMapa = {};
  hidratado = false;
};

/** Hook React para leer el estado persistente del análisis de un certificado específico. */
export const useLecturaCertificado = (idCertificado) => {
  const mapa = useSyncExternalStore(suscribirLecturasIa, obtenerMapaLecturasIa, obtenerMapaLecturasIa);
  return mapa[String(idCertificado)] || null;
};

/** Hook React con la lista de análisis actualmente en curso (para el indicador de la barra superior). */
export const useLecturasIaActivas = () => {
  const mapa = useSyncExternalStore(suscribirLecturasIa, obtenerMapaLecturasIa, obtenerMapaLecturasIa);
  return Object.values(mapa).filter(item => item.analizando);
};
