import { useSyncExternalStore } from 'react';
import { apiFetch, pedirJson, conJson } from './api';

export const TIPOS_APTO = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp'];
// Igual que ArchivoService.MAX_MB_DOCUMENTO en el backend
export const MAX_MB_APTO = 5;

// Validación previa en el navegador (el backend vuelve a validar el contenido real del archivo)
export const validarArchivoApto = (archivo) => {
  if (!archivo) return 'Adjuntá el certificado (PDF o imagen)';
  if (!TIPOS_APTO.includes(archivo.type)) return 'Formato no permitido: subí un PDF, JPG, PNG o WEBP';
  if (archivo.size > MAX_MB_APTO * 1024 * 1024) return `El archivo supera el máximo de ${MAX_MB_APTO} MB`;
  return null;
};

/**
 * Sube un certificado médico. Devuelve { ok, error }.
 * pendiente: quien lo carga no decide si está bien y lo deja para que lo revise un profesor. El socio entra igual; las
 * patologías y el resumen (por ejemplo, los de la IA) quedan sin confirmar hasta que alguien lo apruebe.
 * noApto: el médico NO autoriza la actividad física; el certificado se guarda rechazado.
 */
export const subirCertificado = async (idSocio, archivo, fechaEmision, patologias, resumenIa, pendiente = false, noApto = false) => {
  const datos = new FormData();
  datos.append('archivo', archivo);
  datos.append('fechaEmision', fechaEmision);
  if (patologias?.trim()) datos.append('observacionesPatologias', patologias.trim());
  // resumen del asistente de IA, ya revisado: solo viaja si el usuario tocó "Usar estos datos" en la lectura.
  // El backend lo guarda en la columna resumen_ia del certificado junto con el archivo.
  if (resumenIa?.trim()) datos.append('resumenIa', resumenIa.trim()); // resumen del asistente de IA, ya revisado
  if (pendiente) datos.append('pendiente', 'true');
  // El certificado dice NO APTO: se guarda para que quede constancia, pero rechazado (no habilita el ingreso)
  if (noApto) datos.append('aptoDeclarado', 'false');

  const res = await apiFetch(`/socios/${idSocio}/certificados`, { method: 'POST', body: datos });
  if (res.ok) {
    if (pendiente) actualizarAptosPendientes();
    return { ok: true, certificado: await res.json() };
  }
  const err = await res.json().catch(() => ({}));
  return { ok: false, error: err.error || 'No se pudo cargar el certificado' };
};

// ---- Revisión: un apto queda pendiente para que lo lea un profesor (también deciden recepción y el admin) ----

export const PENDIENTE = 'PENDIENTE_REVISION';
export const esPendiente = (certificado) => certificado?.estadoLegal === PENDIENTE;

// Quién revisa aptos (aprueba, rechaza, corrige las patologías) y quién, además, los carga o los deja pendientes
export const puedeRevisarAptos = (usuario) => ['ADMIN', 'RECEPCION', 'PROFESOR'].includes(usuario?.rol);
export const puedeCargarAptos = (usuario) => ['ADMIN', 'RECEPCION'].includes(usuario?.rol);

/**
 * Aprueba ('VIGENTE'), rechaza ('RECHAZADO', con motivo) o deja pendiente (PENDIENTE) un certificado.
 * Devuelve el certificado actualizado; queda registrado quién lo revisó.
 */
export const cambiarEstadoCertificado = async (idSocio, idCertificado, estado, motivo, confirmaApto = false) => {
  // confirmaApto: quien aprueba un certificado cargado como NO APTO confirma que el médico sí autoriza la actividad
  const certificado = await pedirJson(`/socios/${idSocio}/certificados/${idCertificado}/estado`,
    conJson('PATCH', { estado, motivo, ...(confirmaApto ? { confirmaApto: 'true' } : {}) }), 'No se pudo actualizar el certificado');
  actualizarAptosPendientes();
  return certificado;
};

/** Los certificados que esperan revisión: [{ idSocio, nombreSocio, dni, fotoVersion, certificado }]. */
export const listarAptosPendientes = () => pedirJson('/certificados/pendientes', {}, 'No se pudieron leer los aptos a revisar');

// Contador del menú: se pregunta cada minuto mientras algo lo muestra, y enseguida después de cada cambio
const CADA_MS = 60000;
let pendientes = 0;
const oyentes = new Set();
let temporizador = null;

export const actualizarAptosPendientes = async () => {
  if (oyentes.size === 0) return;
  try {
    const nuevos = (await pedirJson('/certificados/pendientes/cantidad')).pendientes;
    if (nuevos !== pendientes) {
      pendientes = nuevos;
      oyentes.forEach((oyente) => oyente());
    }
  } catch {
    // sin conexión con el servidor: queda lo último que se supo
  }
};

const suscribir = (oyente) => {
  oyentes.add(oyente);
  if (!temporizador) {
    actualizarAptosPendientes();
    temporizador = setInterval(() => { if (!document.hidden) actualizarAptosPendientes(); }, CADA_MS);
  }
  return () => {
    oyentes.delete(oyente);
    if (oyentes.size === 0) {
      clearInterval(temporizador);
      temporizador = null;
    }
  };
};
const ninguno = () => () => {};

/** Cuántos aptos esperan revisión (con activo en false no pregunta). */
export const useAptosPendientes = (activo) =>
  useSyncExternalStore(activo ? suscribir : ninguno, () => (activo ? pendientes : 0));

/**
 * Abre el archivo del certificado en otra pestaña (la descarga necesita el token, por eso no es un link directo).
 */
export const verArchivoCertificado = async (idSocio, idCertificado) => {
  const ventana = window.open('', '_blank'); // se abre antes del await para que el navegador no la bloquee
  const res = await apiFetch(`/socios/${idSocio}/certificados/${idCertificado}/archivo`);
  if (!res.ok) {
    ventana?.close();
    const err = await res.json().catch(() => ({}));
    throw new Error(err.error || 'No se pudo abrir el archivo');
  }
  const url = URL.createObjectURL(await res.blob());
  if (ventana) ventana.location.href = url;
  else window.location.href = url;
};
