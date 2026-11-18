// La demostración de un ejercicio es un video (WebM o MP4) si la dirección termina así; si no, una imagen o un GIF
export const esVideo = (url) => /\.(webm|mp4)(?:[?#].*)?$/i.test(url || '');

// Los videos del catálogo (public/ejercicios y public/gym-exercises) tienen al lado una miniatura fija del mismo nombre
// (.jpg de 160 px, unos 5 KB): las listas muestran esa en lugar de reproducir un video por fila
export const miniaturaDe = (url) => (/^\/(ejercicios|gym-exercises)\/[^?#]+\.webm$/i.test(url || '')
  ? url.replace(/\.webm$/i, '.jpg')
  : null);
