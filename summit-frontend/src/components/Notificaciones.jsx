import { useCallback, useEffect, useRef, useState } from 'react';
import { X } from 'lucide-react';
import { AVISOS } from './avisos';
import { registrarNotificaciones } from '../utils/notificar';

const MAXIMO = 4; // si llegan más, se cae el más viejo de los que se van solos

/**
 * Los avisos de utils/notificar.js. Va una sola vez, en App, abajo a la derecha (en el celular, a lo ancho) y por
 * encima de las ventanas, para que un aviso que sale al cerrar una ventana se siga viendo.
 *
 * <p>Para los lectores de pantalla hay dos regiones fijas: "status" (éxito e info, se anuncian sin interrumpir) y
 * "alert" (error y alerta, se anuncian enseguida). Están siempre montadas, aunque vacías, porque un lector solo anuncia
 * lo que entra a una región que ya existía.</p>
 */
const Notificaciones = () => {
  const [avisos, setAvisos] = useState([]);
  const relojes = useRef(new Map());

  const cerrar = useCallback((id) => {
    clearTimeout(relojes.current.get(id));
    relojes.current.delete(id);
    setAvisos((lista) => lista.filter((a) => a.id !== id));
  }, []);

  const programar = useCallback((aviso) => {
    clearTimeout(relojes.current.get(aviso.id));
    if (aviso.duracion) relojes.current.set(aviso.id, setTimeout(() => cerrar(aviso.id), aviso.duracion));
  }, [cerrar]);

  useEffect(() => registrarNotificaciones((nuevo) => {
    setAvisos((lista) => {
      // El mismo aviso dos veces seguidas (dos clics en Guardar) no se apila: el que estaba vuelve a contar
      const repetido = lista.find((a) => a.tipo === nuevo.tipo && a.texto === nuevo.texto);
      if (repetido) {
        programar(repetido);
        return lista;
      }
      programar(nuevo);
      let resultado = [...lista, nuevo];
      while (resultado.length > MAXIMO) {
        const descartable = resultado.find((a) => a.duracion) || resultado[0];
        clearTimeout(relojes.current.get(descartable.id));
        relojes.current.delete(descartable.id);
        resultado = resultado.filter((a) => a !== descartable);
      }
      return resultado;
    });
  }), [programar]);

  useEffect(() => {
    const pendientes = relojes.current;
    return () => pendientes.forEach(clearTimeout);
  }, []);

  // Con el mouse encima, o con el foco del teclado en su botón, no se va: da tiempo a terminar de leer
  const pausar = (aviso) => { clearTimeout(relojes.current.get(aviso.id)); };
  const seguir = (aviso) => programar(aviso);

  const tarjeta = (aviso) => {
    const { clase, Icono } = AVISOS[aviso.tipo] || AVISOS.info;
    return (
      <div key={aviso.id} data-aviso={aviso.tipo}
        onMouseEnter={() => pausar(aviso)} onMouseLeave={() => seguir(aviso)}
        onFocus={() => pausar(aviso)} onBlur={() => seguir(aviso)}
        className={`pointer-events-auto entra-suave flex items-start gap-2.5 p-3 rounded-xl border text-sm shadow-lg ${clase}`}>
        <Icono className="w-4 h-4 mt-0.5 shrink-0" aria-hidden="true" />
        <div className="flex-1 min-w-0 whitespace-pre-line">
          {aviso.titulo && <p className="font-semibold">{aviso.titulo}</p>}
          {aviso.texto}
        </div>
        {/* En el celular y la tablet, 44 px para el dedo sin agrandar el aviso (los márgenes negativos lo compensan) */}
        <button type="button" onClick={() => cerrar(aviso.id)} aria-label="Cerrar aviso"
          className="p-0.5 tactil:p-3.5 tactil:-m-3 rounded-sm hover:bg-black/5 shrink-0">
          <X className="w-4 h-4" />
        </button>
      </div>
    );
  };

  const urgentes = avisos.filter((a) => a.tipo === 'error' || a.tipo === 'alerta');
  const tranquilos = avisos.filter((a) => a.tipo !== 'error' && a.tipo !== 'alerta');
  return (
    <div className="fixed z-[70] bottom-4 inset-x-4 sm:inset-x-auto sm:right-4 sm:w-96 flex flex-col gap-2 pointer-events-none">
      <div role="alert" aria-live="assertive" className="flex flex-col gap-2">{urgentes.map(tarjeta)}</div>
      <div role="status" aria-live="polite" className="flex flex-col gap-2">{tranquilos.map(tarjeta)}</div>
    </div>
  );
};

export default Notificaciones;
