import { useEffect, useId, useRef } from 'react';
import { X } from 'lucide-react';

// Lo que puede recibir el foco con Tab dentro de la ventana
const ENFOCABLES = 'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), select:not([disabled]), '
  + 'textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * Ventana modal reutilizable. "pie" recibe los botones de acción; "extra", algo para la derecha del título (por
 * ejemplo, los botones del PDF). alto: una clase de alto fijo (h-[92dvh]) para las ventanas grandes que no deben
 * cambiar de tamaño mientras se cargan. encima: va por arriba de otra ventana (las confirmaciones).
 *
 * <p>Se maneja con el teclado: Escape la cierra, Tab no se escapa a la página de atrás, al abrirse el foco entra a la
 * ventana (si ningún campo lo pidió con autoFocus) y al cerrarse vuelve a donde estaba. El título la nombra para los
 * lectores de pantalla.</p>
 *
 * <p>descripcionId: el id del texto que explica la ventana (por ejemplo, la pregunta de una confirmación). El lector de
 * pantalla lo lee al abrirse, junto con el título; sin esto anunciaba "Confirmar, diálogo" sin decir qué se confirma.</p>
 *
 * <p>bloqueada: mientras hay algo en curso que no se puede cortar (un cobro), ni Escape, ni el clic afuera, ni la X la
 * cierran: así nadie pierde de vista si el cobro salió.</p>
 */
const Modal = ({ titulo, subtitulo, onClose, children, pie, extra, ancho = 'max-w-lg', alto = '', encima = false, bloqueada = false,
  descripcionId }) => {
  const idTitulo = useId();
  const ventana = useRef(null);

  useEffect(() => {
    const anterior = document.activeElement;
    // Si un campo de adentro ya tomó el foco (autoFocus), se respeta
    if (ventana.current && !ventana.current.contains(document.activeElement)) {
      ventana.current.focus();
    }
    return () => {
      if (anterior instanceof HTMLElement && document.contains(anterior)) anterior.focus();
    };
  }, []);

  const teclado = (e) => {
    if (e.key === 'Escape') {
      // Solo esta ventana: si hay otra debajo, sigue abierta
      e.stopPropagation();
      if (!bloqueada) onClose();
      return;
    }
    if (e.key !== 'Tab' || !ventana.current) return;
    const enfocables = [...ventana.current.querySelectorAll(ENFOCABLES)].filter((el) => el.offsetParent !== null);
    if (enfocables.length === 0) {
      e.preventDefault();
      return;
    }
    const primero = enfocables[0];
    const ultimo = enfocables[enfocables.length - 1];
    if (e.shiftKey && (document.activeElement === primero || document.activeElement === ventana.current)) {
      e.preventDefault();
      ultimo.focus();
    } else if (!e.shiftKey && document.activeElement === ultimo) {
      e.preventDefault();
      primero.focus();
    }
  };

  return (
    <div
      className={`fixed inset-0 ${encima ? 'z-[60]' : 'z-50'} flex items-center justify-center p-3 bg-gray-900/50 backdrop-blur-xs`}
      onMouseDown={(e) => { if (!bloqueada && e.target === e.currentTarget) onClose(); }}
      onKeyDown={teclado}
    >
      {/* dvh: en el celular, el alto que queda visible con las barras del navegador (vh incluye lo que tapan) */}
      <div ref={ventana} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby={idTitulo}
        aria-describedby={descripcionId}
        className={`bg-white rounded-xl shadow-xl w-full ${ancho} ${alto} max-h-[92vh] supports-[height:100dvh]:max-h-[92dvh] flex flex-col focus:outline-hidden`}>
        <div className="flex justify-between items-start gap-3 px-4 py-3 border-b border-slate-100">
          <div className="min-w-0 flex-1">
            <h3 id={idTitulo} className="text-base font-bold text-slate-800 leading-snug">{titulo}</h3>
            {subtitulo && <p className="text-xs text-slate-500 mt-0.5">{subtitulo}</p>}
          </div>
          {extra && <div className="shrink-0">{extra}</div>}
          {/* En el celular y la tablet, 44 px para el dedo sin mover el título */}
          <button type="button" onClick={onClose} disabled={bloqueada} className="text-slate-500 hover:text-slate-600 p-1 tactil:p-3 tactil:-m-2 rounded-lg hover:bg-slate-100 shrink-0 disabled:opacity-40 disabled:cursor-wait" aria-label="Cerrar">
            <X className="w-5 h-5" />
          </button>
        </div>
        <div className="p-4 overflow-y-auto flex-1">{children}</div>
        {pie && <div className="px-4 py-2.5 border-t border-slate-100 flex flex-wrap justify-end gap-2">{pie}</div>}
      </div>
    </div>
  );
};

export default Modal;
