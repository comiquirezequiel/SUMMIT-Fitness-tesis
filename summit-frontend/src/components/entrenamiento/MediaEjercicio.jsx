// La demostración de un ejercicio: un video corto (WebM o MP4) o una imagen (GIF, PNG, JPG). Los de
// public/gym-exercises son WebM: pesan la décima parte que el GIF original. El video va sin sonido, en bucle y sin
// controles, para que se vea igual que un GIF. miniatura: en una lista, la imagen fija del video (si la tiene), así no se
// reproducen decenas de videos a la vez.
import { esVideo, miniaturaDe } from '../../utils/media';

const MediaEjercicio = ({ src, alt = '', className = '', onError, perezoso = false, miniatura = false }) => {
  const fija = miniaturaDe(src);
  if (miniatura && fija) {
    return <img src={fija} alt={alt} onError={onError} loading="lazy" className={className} />;
  }
  if (esVideo(src)) {
    return (
      <video
        src={src}
        autoPlay
        loop
        muted
        playsInline
        disablePictureInPicture
        poster={fija || undefined}
        preload={perezoso ? 'metadata' : 'auto'}
        aria-label={alt || undefined}
        aria-hidden={alt ? undefined : true}
        onError={onError}
        className={className}
      />
    );
  }
  return <img src={src} alt={alt} onError={onError} loading={perezoso ? 'lazy' : undefined} className={className} />;
};

export default MediaEjercicio;
