import archivosGif from 'virtual:gifs-ejercicios';
import { API_URL } from '../../services/config';
import catalogoEjercicios from '../../data/catalogoEjercicios.json';

// Músculos del modelo del cuerpo (data/musculos.js) y su grupo muscular en el catálogo de ejercicios. Cada ejercicio
// del catálogo trae svgTargetId: el músculo del modelo que trabaja (ver DataSeeder). Lo usan el catálogo interactivo
// (Ejercicios) y el constructor de rutinas para buscar ejercicios tocando el cuerpo.

export const GRUPO_DE_MUSCULO = {
  'pecho-superior': 'PECHO', 'pecho-medio': 'PECHO', 'pecho-inferior': 'PECHO',
  'deltoide-frontal': 'HOMBROS', 'deltoide-lateral': 'HOMBROS', 'deltoides-posterior': 'HOMBROS',
  'cabeza-larga': 'BICEPS', 'cabeza-corta': 'BICEPS',
  'antebrazo-braquiorradial': 'BICEPS', 'antebrazo-flexores': 'BICEPS', 'antebrazo-extensores': 'BICEPS',
  'triceps-larga': 'TRICEPS', 'triceps-lateral': 'TRICEPS', 'triceps-medial': 'TRICEPS',
  'recto-abdominal': 'ABDOMINALES', oblicuos: 'CORE', 'serrato-anterior': 'CORE',
  'trapecio-superior': 'ESPALDA', 'espalda-alta': 'ESPALDA', 'dorsales-anchos': 'ESPALDA', lumbar: 'ESPALDA',
  cuadriceps: 'CUADRICEPS', aductores: 'CUADRICEPS', 'tibia-anterior': 'PANTORRILLAS',
  gluteo: 'GLUTEOS', abductores: 'GLUTEOS', isquiotibiales: 'ISQUIOS', gemelos: 'PANTORRILLAS',
};

export const SECTORES_POR_GRUPO = {
  PECHO: [
    { id: 'pecho-medio', titulo: 'Pecho Medio' },
    { id: 'pecho-superior', titulo: 'Pecho Superior' },
    { id: 'pecho-inferior', titulo: 'Pecho Inferior' },
  ],
  ESPALDA: [
    { id: 'dorsales-anchos', titulo: 'Dorsales Anchos' },
    { id: 'espalda-alta', titulo: 'Espalda Alta y Media' },
    { id: 'trapecio-superior', titulo: 'Trapecio Superior' },
    { id: 'lumbar', titulo: 'Zona Lumbar' },
  ],
  HOMBROS: [
    { id: 'deltoide-frontal', titulo: 'Hombro Frontal' },
    { id: 'deltoide-lateral', titulo: 'Hombro Lateral' },
    { id: 'deltoides-posterior', titulo: 'Hombro Posterior' },
  ],
  BICEPS: [
    { id: 'cabeza-corta', titulo: 'Bíceps — Cabeza Corta' },
    { id: 'cabeza-larga', titulo: 'Bíceps — Cabeza Larga' },
    { id: 'antebrazo-braquiorradial', titulo: 'Braquiorradial / Antebrazo' },
    { id: 'antebrazo-flexores', titulo: 'Antebrazo — Flexores' },
    { id: 'antebrazo-extensores', titulo: 'Antebrazo — Extensores' },
  ],
  TRICEPS: [
    { id: 'triceps-lateral', titulo: 'Tríceps — Cabeza Lateral' },
    { id: 'triceps-larga', titulo: 'Tríceps — Cabeza Larga' },
    { id: 'triceps-medial', titulo: 'Tríceps — Cabeza Medial' },
  ],
  CUADRICEPS: [
    { id: 'cuadriceps', titulo: 'Cuádriceps' },
    { id: 'aductores', titulo: 'Aductores' },
  ],
  ISQUIOS: [
    { id: 'isquiotibiales', titulo: 'Isquiotibiales' },
  ],
  GLUTEOS: [
    { id: 'gluteo', titulo: 'Glúteo Mayor y Medio' },
    { id: 'abductores', titulo: 'Abductores de Cadera' },
  ],
  PANTORRILLAS: [
    { id: 'gemelos', titulo: 'Gemelos y Sóleo' },
    { id: 'tibia-anterior', titulo: 'Tibial Anterior' },
  ],
  ABDOMINALES: [
    { id: 'recto-abdominal', titulo: 'Recto Abdominal' },
  ],
  CORE: [
    { id: 'oblicuos', titulo: 'Oblicuos' },
    { id: 'serrato-anterior', titulo: 'Serrato Anterior' },
    { id: 'recto-abdominal', titulo: 'Core / Recto Abdominal' },
  ],
};

export const sectorPorDefecto = (grupo) => SECTORES_POR_GRUPO[grupo]?.[0]?.id || '';

// Catálogo completo de ejercicios en español con su músculo/sector, grupo muscular y GIF demostrativo.
export const EJERCICIOS_CON_GIF = catalogoEjercicios;

export const normalizarSlug = (texto) =>
  (texto || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');

// Detecta automáticamente todos los GIFs colocados en public/gym-exercises/ (incluyendo los que se añadan a futuro)
// (la lista de nombres la arma vite.config.js; los archivos se sirven desde /gym-exercises/, sin empaquetarlos)
export const ARCHIVOS_GIF_DISPONIBLES = archivosGif
  .map((archivo) => ({ archivo, url: `/gym-exercises/${archivo}` }))
  .sort((a, b) => a.archivo.localeCompare(b.archivo, 'es'));

const GIFS_POR_SLUG = new Map(
  ARCHIVOS_GIF_DISPONIBLES.map(({ archivo, url }) => {
    const base = archivo.replace(/\.[^.]+$/, '');
    return [normalizarSlug(base), url];
  }),
);

// Los GIF de gym-exercises/ se pasaron a WebM: un ejercicio que todavía guarda la ruta vieja (/gym-exercises/x.gif)
// muestra el video del mismo nombre, si está.
const EN_LA_CARPETA = new Set(ARCHIVOS_GIF_DISPONIBLES.map(({ url }) => url));
const conVideoSiHay = (url) => {
  if (!/^\/gym-exercises\/.+\.gif$/i.test(url) || EN_LA_CARPETA.has(url)) return url;
  const video = url.replace(/\.gif$/i, '.webm');
  return EN_LA_CARPETA.has(video) ? video : url;
};

const GIF_POR_NOMBRE = new Map(
  EJERCICIOS_CON_GIF.map((e) => [normalizarSlug(e.nombre), e.urlMedia]),
);

/**
 * Resuelve la URL del GIF demostrativo de un ejercicio (desde su urlMedia, el catálogo base o la carpeta gym-exercises/).
 * Acepta el objeto ejercicio ({ urlMedia, nombre, nombreEjercicio }) o directamente (urlMedia, nombre).
 */
export const resolverUrlMedia = (ejercicioOUrl, nombreOpcional = '') => {
  const esObjeto = ejercicioOUrl && typeof ejercicioOUrl === 'object';
  const urlRaw = esObjeto ? ejercicioOUrl.urlMedia : ejercicioOUrl;
  const nombre = esObjeto ? (ejercicioOUrl.nombre || ejercicioOUrl.nombreEjercicio || '') : nombreOpcional;

  if (typeof urlRaw === 'string' && urlRaw.trim()) {
    const limpia = urlRaw.trim();
    if (limpia.startsWith('/api/')) {
      return `${API_URL.replace(/\/$/, '')}${limpia.replace(/^\/api/, '')}`;
    }
    if (/^(https?:\/\/|data:|blob:)/i.test(limpia)) return limpia;
    if (limpia.startsWith('/')) return conVideoSiHay(limpia);
    if (limpia.startsWith('gym-exercises/')) return conVideoSiHay(`/${limpia}`);
    return conVideoSiHay(`/gym-exercises/${limpia}`);
  }
  if (nombre) {
    const slug = normalizarSlug(nombre);
    return GIF_POR_NOMBRE.get(slug) || GIFS_POR_SLUG.get(slug) || null;
  }
  return null;
};

/**
 * Ejercicios del catálogo para un músculo del modelo: los que lo trabajan directo y, aparte, los demás de su grupo.
 * Devuelve { directos, delGrupo, grupo }.
 */
export const ejerciciosDelMusculo = (catalogo, idMusculo) => {
  const grupo = GRUPO_DE_MUSCULO[idMusculo] || null;
  const directos = catalogo.filter((e) => e.svgTargetId === idMusculo);
  const delGrupo = grupo ? catalogo.filter((e) => e.svgTargetId !== idMusculo && e.grupoMuscular === grupo) : [];
  return { directos, delGrupo, grupo };
};
