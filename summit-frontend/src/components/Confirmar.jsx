import { useEffect, useRef, useState } from 'react';
import Modal from './Modal';
import { botonPrimario, botonSecundario, inputClass } from './Campo';
import { registrarConfirmaciones } from '../utils/confirmar';

// bg-peligro y no bg-rose-700: rose-700 en modo oscuro pasa a ser un rosado claro y el texto blanco no se leía
const botonPeligro =
  'px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-white bg-peligro hover:bg-peligro-oscuro disabled:opacity-50 rounded-lg transition-colors flex items-center justify-center gap-1.5';

/**
 * La ventana de las confirmaciones, los pedidos de texto y los avisos de utils/confirmar.js. Va una sola vez, en App.
 * Si llegan varios pedidos, se muestran de a uno.
 */
const Confirmaciones = () => {
  const [cola, setCola] = useState([]);
  const [texto, setTexto] = useState('');
  const cancelarRef = useRef(null);
  const campoRef = useRef(null);

  useEffect(() => registrarConfirmaciones((pedido) => setCola((c) => [...c, pedido])), []);

  const actual = cola[0];
  useEffect(() => {
    if (!actual) return;
    // El foco arranca en lo más seguro: el campo de texto si lo hay; si no, "Cancelar". En el cuadro siguiente: Modal
    // también mueve el foco al abrirse (a la ventana), y así este gana siempre, sin depender del orden de los efectos
    const cuadro = requestAnimationFrame(() => (actual.tipo === 'texto' ? campoRef : cancelarRef).current?.focus());
    return () => cancelAnimationFrame(cuadro);
  }, [actual]);

  if (!actual) return null;

  const responder = (valor) => {
    actual.resolver(valor);
    setTexto('');
    setCola((c) => c.slice(1));
  };
  const cancelar = () => responder(actual.tipo === 'texto' ? null : false);
  const minimo = actual.minimo ?? 1;
  const textoValido = texto.trim().length >= minimo;
  const aceptar = (e) => {
    e?.preventDefault();
    if (actual.tipo === 'texto') {
      if (textoValido) responder(texto.trim());
    } else {
      responder(true);
    }
  };

  const titulo = actual.titulo || (actual.tipo === 'aviso' ? 'Aviso' : 'Confirmar');
  return (
    <Modal titulo={titulo} onClose={cancelar} ancho="max-w-md" encima descripcionId="confirmar-mensaje"
      pie={actual.tipo === 'aviso'
        ? <button type="button" ref={cancelarRef} onClick={() => responder(true)} className={botonPrimario}>Entendido</button>
        : <>
          <button type="button" ref={cancelarRef} onClick={cancelar} className={botonSecundario}>{actual.cancelar || 'Cancelar'}</button>
          <button type="submit" form="form-confirmar" disabled={actual.tipo === 'texto' && !textoValido}
            className={actual.peligro ? botonPeligro : botonPrimario}>
            {actual.confirmar || 'Confirmar'}
          </button>
        </>}>
      <form id="form-confirmar" onSubmit={aceptar}>
        <p id="confirmar-mensaje" className="text-sm text-slate-700 whitespace-pre-line">{actual.mensaje}</p>
        {actual.tipo === 'texto' && (
          <label className="block mt-3">
            <span className="block text-xs font-semibold text-slate-600 mb-1 uppercase tracking-wide">{actual.etiqueta || 'Motivo'}</span>
            <input ref={campoRef} value={texto} onChange={(e) => setTexto(e.target.value)} maxLength={actual.maximo || 200}
              className={inputClass} />
            {minimo > 1 && <span className="block text-xs text-slate-500 mt-0.5">Al menos {minimo} caracteres. Queda registrado.</span>}
          </label>
        )}
      </form>
    </Modal>
  );
};

export default Confirmaciones;
