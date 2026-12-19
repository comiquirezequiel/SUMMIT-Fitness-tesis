import { useEffect, useRef, useState } from 'react';
import { AlertTriangle, CheckCircle2, Loader2, RefreshCw, ScanFace, XCircle } from 'lucide-react';
import Modal from '../Modal';
import { botonPrimario, botonSecundario } from '../Campo';
import { cancelarPedidoCamara, disponibilidadFacial, pedirAltaFacial, usePedidoCamara } from '../../services/facial';
import { notificar } from '../../utils/notificar';

// El alta facial con la cámara de recepción: las piezas que comparten la ficha (IngresoFacialSocio) y "Nuevo socio", la
// sección del formulario de "Nuevo socio" y la ventana que hace el alta apenas el socio queda registrado.

export const AVISO_CAMARA_APAGADA = 'La cámara está apagada: se prende solo para el alta y después se vuelve a apagar (no '
  + 'reconoce a nadie).';

/** El consentimiento por escrito: sin él no se hace el alta (dato biométrico, Ley 25.326). */
export const ConsentimientoFacial = ({ quien = 'El socio', para = 'en el ingreso', sinFirma = 'entra con el DNI', checked,
  onChange, disabled = false }) => (
  <label className={`flex items-start gap-2 text-sm text-slate-700 ${disabled ? 'opacity-60' : 'cursor-pointer'}`}>
    <input type="checkbox" className="mt-1" checked={checked} disabled={disabled}
      onChange={(e) => onChange(e.target.checked)} />
    <span>
      {quien} <b>firmó el consentimiento por escrito</b> para usar su cara {para} (dato biométrico, Ley 25.326). Es
      optativo: si no lo firma, {sinFirma}.
    </span>
  </label>
);

/** Cómo va el alta: lo que dice la cámara y una barrita por captura. children: un botón a la derecha (Cancelar). */
export const ProgresoAltaFacial = ({ mensaje, capturas = 0, total = 0, children }) => (
  <div className="flex items-center gap-3" role="status" aria-live="polite">
    <Loader2 className="w-5 h-5 animate-spin text-violet-600 shrink-0" aria-hidden="true" />
    <div className="flex-1 min-w-0">
      <p className="text-sm font-semibold text-slate-800">{mensaje}</p>
      {total > 0 && (
        <div className="mt-1 flex gap-1" aria-label={`Captura ${capturas} de ${total}`}>
          {Array.from({ length: total }, (_, i) => (
            <span key={i} className={`h-1.5 flex-1 rounded-full ${i < capturas ? 'bg-violet-500' : 'bg-slate-200'}`} />
          ))}
        </div>
      )}
    </div>
    {children}
  </div>
);

// Sin cámara para el alta se vuelve a preguntar solo cada tanto: la están prendiendo, o abren el programa
const REVISAR_CADA_MS = 10_000;

/**
 * Si se puede hacer un alta facial ahora (antes de que el socio exista): null hasta saberlo o si no se pudo preguntar;
 * si no, { habilitado, camaraDisponible, camaraApagada, motivoSinCamara }. pausada: no pregunta (por ejemplo, mientras
 * la ventana de la foto tiene la cámara prestada); al despausarse vuelve a preguntar. Devuelve [disponibilidad, revisar].
 */
export const useDisponibilidadFacial = (pausada = false) => {
  const [disponibilidad, setDisponibilidad] = useState(null);
  const [vuelta, setVuelta] = useState(0); // "Revisar de nuevo"

  useEffect(() => {
    if (pausada) return undefined;
    let vigente = true;
    let reloj = null;
    const consultar = async () => {
      const d = await disponibilidadFacial();
      if (!vigente) return;
      if (d) setDisponibilidad(d);
      if (d?.habilitado && !d.camaraDisponible) reloj = setTimeout(consultar, REVISAR_CADA_MS);
    };
    consultar();
    return () => {
      vigente = false;
      clearTimeout(reloj);
    };
  }, [pausada, vuelta]);

  return [disponibilidad, () => setVuelta((v) => v + 1)];
};

/**
 * La sección "Ingreso facial" del formulario de "Nuevo socio": el consentimiento y si la mejor captura queda como foto.
 * El alta se hace al registrarlo (VentanaAltaFacial). Si el ingreso facial está apagado en el gimnasio, no se muestra.
 * tieneFoto: ya se sacó una foto en el formulario (entonces no se ofrece la captura como foto).
 */
export const SeccionIngresoFacial = ({ disponibilidad, onRevisar, activo, onActivo, usarComoFoto, onUsarComoFoto, tieneFoto }) => {
  if (!disponibilidad?.habilitado) return null;
  const disponible = disponibilidad.camaraDisponible;
  return (
    <section className="space-y-3">
      <h2 className="text-base font-bold text-slate-800 flex items-center gap-2 border-b border-slate-100 pb-3">
        <ScanFace className="w-5 h-5 text-acento-500" aria-hidden="true" /> Ingreso facial{' '}
        <span className="text-sm font-normal text-slate-500">(opcional)</span>
      </h2>
      <p className="text-sm text-slate-500">
        Entra mirando la cámara de recepción, sin dar el DNI. El alta se hace al registrarlo, antes del cobro.
      </p>
      <ConsentimientoFacial checked={activo} onChange={onActivo} disabled={!activo && !disponible} />
      {activo && (
        <div className="pl-6 space-y-2">
          {!tieneFoto && (
            <label className="flex items-start gap-2 text-sm text-slate-700 cursor-pointer">
              <input type="checkbox" className="mt-1" checked={usarComoFoto}
                onChange={(e) => onUsarComoFoto(e.target.checked)} />
              <span>Usar la mejor captura como foto del socio</span>
            </label>
          )}
          <p className="text-xs text-slate-500">
            Al registrarlo, pedile que se pare frente a la cámara de recepción, cerca y de frente, con buena luz. Las
            capturas se toman solas.{disponibilidad.camaraApagada && ` ${AVISO_CAMARA_APAGADA}`}
          </p>
        </div>
      )}
      {!disponible && (
        <div className="flex items-start gap-2 p-2.5 rounded-lg bg-amber-50 border border-amber-100 text-xs text-amber-800">
          <AlertTriangle className="w-4 h-4 shrink-0 mt-px" aria-hidden="true" />
          <p className="flex-1">
            {disponibilidad.motivoSinCamara || 'La cámara de recepción no está disponible.'}
            {activo && ' Si sigue así al registrarlo, el alta facial se puede reintentar o hacer después desde la ficha.'}
          </p>
          <button type="button" onClick={onRevisar}
            className="shrink-0 inline-flex items-center gap-1 font-semibold text-amber-900 hover:underline">
            <RefreshCw className="w-3.5 h-3.5" aria-hidden="true" /> Revisar
          </button>
        </div>
      )}
    </section>
  );
};

const terminaConPunto = (texto) => (/[.!?]$/.test(texto.trim()) ? texto.trim() : `${texto.trim()}.`);

/**
 * La ventana del alta facial de un socio recién registrado: le pide el alta a la cámara apenas se abre (el
 * consentimiento ya se marcó en el formulario) y muestra cómo va. Si sale bien, se cierra sola; si la cara se parece a
 * la de otra persona enrolada, primero lo muestra (puede ser alguien que ya tenía cuenta). Si falla, se puede reintentar
 * o seguir sin ingreso facial. Cerrarla nunca deja al socio a medias: ya quedó registrado.
 *
 * onTerminar recibe { ok: true, mensaje, aviso, conFoto } o { ok: false, error }. antesDelCobro: los botones dicen
 * "Seguir al cobro" (si no, la ventana se abrió desde la pantalla final).
 */
export const VentanaAltaFacial = ({ socio, usarComoFoto, camaraApagada, antesDelCobro = true, onTerminar }) => {
  const [problema, setProblema] = useState(null); // { cancelado, mensaje }: no se hizo (se puede reintentar)
  const [conAviso, setConAviso] = useState(null); // el alta salió bien pero la cara se parece a la de otra persona
  const [pidiendo, setPidiendo] = useState(false);
  const empezada = useRef(false);
  const cerrada = useRef(false);

  const { pedido, seguir, cancelar, limpiar } = usePedidoCamara((p) => {
    limpiar();
    if (p.estado === 'LISTO') {
      const listo = { ok: true, mensaje: p.resultado, aviso: p.aviso, conFoto: Boolean(p.conFoto) };
      if (p.aviso) {
        setConAviso(listo);
      } else {
        notificar.exito(p.resultado || 'Alta facial lista');
        onTerminar(listo);
      }
    } else if (p.estado === 'CANCELADO') {
      // Lo canceló otro (apagaron la cámara) o venció
      setProblema({ cancelado: true, mensaje: p.mensaje && p.mensaje !== 'Cancelado' ? p.mensaje : 'Se canceló el pedido a la cámara' });
    } else {
      setProblema({ cancelado: false, mensaje: p.mensaje || 'La cámara no pudo hacer el alta' });
    }
  });

  const empezar = async () => {
    setProblema(null);
    setPidiendo(true);
    try {
      const nuevo = await pedirAltaFacial(socio.idSocio, true, usarComoFoto);
      // Se cerró la ventana mientras se pedía: que la cámara no quede esperando a nadie
      if (cerrada.current) {
        cancelarPedidoCamara(nuevo.id);
        return;
      }
      seguir(nuevo);
    } catch (e) {
      setProblema({ cancelado: false, mensaje: e.message });
    } finally {
      setPidiendo(false);
    }
  };

  // Se pide una sola vez al abrirse (en desarrollo, React monta los efectos dos veces)
  useEffect(() => {
    if (empezada.current) return;
    empezada.current = true;
    empezar();
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const cancelarAlta = async () => {
    await cancelar();
    setProblema({ cancelado: true, mensaje: 'Cancelaste el alta facial' });
  };

  const cerrar = async () => {
    cerrada.current = true;
    if (conAviso) {
      onTerminar(conAviso);
      return;
    }
    await cancelar();
    onTerminar({ ok: false, error: problema?.mensaje || 'Se cerró la ventana sin terminar el alta facial' });
  };

  const primerNombre = socio.nombreCompleto.split(' ')[0];
  const textoSeguir = antesDelCobro ? 'Seguir al cobro' : 'Listo';

  let contenido;
  let pie;
  if (conAviso) {
    contenido = (
      <div className="space-y-3">
        <div className="flex items-start gap-2 p-3 rounded-lg bg-emerald-50 text-sm text-emerald-800">
          <CheckCircle2 className="w-5 h-5 shrink-0" aria-hidden="true" /> <p>{conAviso.mensaje}</p>
        </div>
        <div className="flex items-start gap-2 p-3 rounded-lg bg-amber-50 border border-amber-100 text-sm text-amber-800" role="alert">
          <AlertTriangle className="w-5 h-5 shrink-0" aria-hidden="true" />
          <div>
            <p className="font-semibold">Revisá esta alta facial</p>
            <p>{conAviso.aviso}</p>
          </div>
        </div>
      </div>
    );
    pie = <button type="button" onClick={cerrar} className={botonPrimario}>{textoSeguir}</button>;
  } else if (problema) {
    const Icono = problema.cancelado ? AlertTriangle : XCircle;
    contenido = (
      <div className="space-y-3">
        <div className={`flex items-start gap-2 p-3 rounded-lg text-sm ${problema.cancelado ? 'bg-amber-50 text-amber-800' : 'bg-rose-50 text-rose-700'}`}
          role="alert">
          <Icono className="w-5 h-5 shrink-0" aria-hidden="true" />
          <div>
            <p className="font-semibold">{problema.cancelado ? 'El alta facial se detuvo' : 'No se pudo hacer el alta facial'}</p>
            <p>{terminaConPunto(problema.mensaje)}</p>
          </div>
        </div>
        <p className="text-sm text-slate-500">
          {socio.nombreCompleto} ya quedó registrado. Podés reintentarla ahora o hacerla después desde su ficha; mientras
          tanto entra con el DNI.
        </p>
      </div>
    );
    pie = (
      <>
        <button type="button" onClick={cerrar} className={botonSecundario}>
          {antesDelCobro ? 'Seguir sin ingreso facial' : 'Cerrar'}
        </button>
        <button type="button" onClick={empezar} disabled={pidiendo} className={botonPrimario}>
          <ScanFace className="w-4 h-4" aria-hidden="true" /> Reintentar
        </button>
      </>
    );
  } else {
    contenido = (
      <div className="space-y-4">
        <div className="flex items-center gap-3">
          <div className="w-12 h-12 rounded-full bg-violet-50 border border-violet-100 flex items-center justify-center shrink-0">
            <ScanFace className="w-7 h-7 text-violet-600" aria-hidden="true" />
          </div>
          <div>
            <p className="font-semibold text-slate-800">Pedile a {primerNombre} que se pare frente a la cámara de recepción</p>
            <p className="text-sm text-slate-500">Cerca y de frente, con buena luz. Las capturas se toman solas.</p>
          </div>
        </div>
        {camaraApagada && <p className="text-xs text-slate-500">{AVISO_CAMARA_APAGADA}</p>}
        <div className="rounded-lg border border-slate-200 bg-slate-50/60 p-3">
          <ProgresoAltaFacial mensaje={pedido?.mensaje || 'Pidiendo la cámara...'} capturas={pedido?.capturas}
            total={pedido?.total} />
        </div>
      </div>
    );
    pie = (
      <button type="button" onClick={cancelarAlta} disabled={!pedido} className={botonSecundario}>Cancelar</button>
    );
  }

  return (
    <Modal titulo="Alta facial" subtitulo={`${socio.nombreCompleto} · DNI ${socio.dni}`} onClose={cerrar} pie={pie}>
      {contenido}
    </Modal>
  );
};
