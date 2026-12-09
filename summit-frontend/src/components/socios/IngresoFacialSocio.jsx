import { useCallback, useEffect, useState } from 'react';
import { Loader2, ScanFace, Trash2, X } from 'lucide-react';
import { botonPrimario, botonSecundario } from '../Campo';
import { borrarDatosFaciales, estadoFacialSocio, pedirAltaFacial, usePedidoCamara } from '../../services/facial';
import { formatFecha } from '../../utils/formato';
import { confirmar } from '../../utils/confirmar';
import { notificar } from '../../utils/notificar';

// Los textos que cambian: un socio ingresa y un profesor marca su entrada y su salida (y no tiene foto)
const TEXTOS = {
  socio: {
    enrolado: 'Entra con reconocimiento facial',
    sinEnrolar: 'No tiene ingreso facial: entra con el DNI',
    rehacer: 'Su alta facial es del reconocimiento anterior y la cámara ya no la usa: hacela de nuevo para que vuelva a entrar por la cara.',
    quien: 'El socio',
    para: 'en el ingreso',
    sinFirma: 'sigue entrando con el DNI',
    borrar: 'Deja de entrar con la cara (sigue con el DNI)',
  },
  profesor: {
    enrolado: 'Marca su entrada y su salida con la cara',
    sinEnrolar: 'No tiene ingreso facial: marca con el DNI',
    rehacer: 'Su alta facial es del reconocimiento anterior y la cámara ya no la usa: hacela de nuevo para que vuelva a marcar con la cara.',
    quien: 'El profesor',
    para: 'en la entrada y la salida de sus turnos',
    sinFirma: 'sigue marcando con el DNI',
    borrar: 'Deja de marcar con la cara (sigue con el DNI)',
  },
};

/**
 * Ingreso facial de un socio (en su ficha) o de un profesor (en Gestión de personal > Equipo, solo el administrador): si
 * usa la cara, el alta (o volver a enrolarlo) con la cámara de recepción y el borrado de sus datos faciales. Solo
 * vectores, cifrados, y con consentimiento por escrito (Ley 25.326). Si el ingreso facial está apagado en el gimnasio, no
 * se muestra.
 * socio: { idSocio, nombreCompleto } (de un profesor, su idUsuario). tieneFoto: si no tiene, se propone usar la mejor
 * captura como su foto. onFotoNueva: se guardó la foto del alta.
 */
const IngresoFacialSocio = ({ socio, profesor = false, tieneFoto, onFotoNueva }) => {
  const textos = profesor ? TEXTOS.profesor : TEXTOS.socio;
  const [estado, setEstado] = useState(null);
  const [formulario, setFormulario] = useState(null); // { consentimiento, usarComoFoto } mientras se prepara el alta
  const [empezando, setEmpezando] = useState(false);
  const [error, setError] = useState('');

  const cargar = useCallback(async () => {
    try {
      setEstado(await estadoFacialSocio(socio.idSocio));
    } catch {
      setEstado(null);
    }
  }, [socio.idSocio]);

  useEffect(() => { cargar(); }, [cargar]);

  const { pedido, seguir, cancelar, limpiar } = usePedidoCamara((p) => {
    if (p.estado === 'LISTO') {
      notificar.exito(p.resultado || 'Alta facial lista');
      if (p.aviso) notificar.alerta(p.aviso, { titulo: 'Revisá esta alta facial' });
      if (formulario?.usarComoFoto) onFotoNueva?.();
      setFormulario(null);
      limpiar();
      cargar();
    } else if (p.estado === 'ERROR') {
      setError(p.mensaje);
    }
  });

  if (!estado?.habilitado) return null;
  const enCurso = Boolean(pedido) && (pedido.estado === 'PENDIENTE' || pedido.estado === 'EN_CURSO');

  const empezar = async () => {
    setEmpezando(true);
    setError('');
    try {
      seguir(await pedirAltaFacial(socio.idSocio, formulario.consentimiento, formulario.usarComoFoto));
    } catch (e) {
      setError(e.message);
    } finally {
      setEmpezando(false);
    }
  };

  const borrar = async () => {
    if (!await confirmar(`¿Borrar los datos faciales de ${socio.nombreCompleto}? ${textos.borrar} y su consentimiento queda como retirado.`, { confirmar: 'Borrar datos faciales' })) return;
    try {
      const r = await borrarDatosFaciales(socio.idSocio);
      notificar.exito(`Se borraron los datos faciales de ${socio.nombreCompleto} (${r.borrados} vectores).`);
      cargar();
    } catch (e) {
      notificar.error(e.message);
    }
  };

  return (
    <div className="rounded-lg border border-slate-200 p-3 space-y-2">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="text-sm">
          <p className="font-semibold text-slate-800 flex items-center gap-1.5">
            <ScanFace className="w-4 h-4 text-violet-600" aria-hidden="true" />
            {estado.enrolado ? textos.enrolado : textos.sinEnrolar}
          </p>
          {estado.altaDesactualizada && (
            <p className="text-xs text-amber-700 mt-0.5">{textos.rehacer}</p>
          )}
          {estado.enrolado && (
            <p className="text-xs text-slate-500 mt-0.5">
              {estado.consentimiento && `Consentimiento firmado el ${formatFecha(estado.consentimiento.substring(0, 10))}${estado.consentimientoRegistradoPor ? ` (lo registró ${estado.consentimientoRegistradoPor})` : ''}. `}
              {estado.capturasAlta} capturas del alta{estado.recientes ? ` y ${estado.recientes} lecturas recientes` : ''}.
              {estado.capturasRenovadas > 0 && estado.ultimaRenovacion && ` ${estado.capturasRenovadas === 1 ? 'Una captura del alta se renovó' : `${estado.capturasRenovadas} capturas del alta se renovaron`} sola${estado.capturasRenovadas === 1 ? '' : 's'} con sus ingresos (la última, el ${formatFecha(estado.ultimaRenovacion.substring(0, 10))}).`}
              Para reconocerlo se guardan números cifrados, no fotos{profesor ? '' : ' (la foto del socio va aparte)'}.
            </p>
          )}
          {!estado.camaraDisponible && !enCurso && (
            <p className="text-xs text-amber-700 mt-0.5">{estado.motivoSinCamara || 'La cámara de recepción no está disponible.'}</p>
          )}
        </div>
        {!formulario && !enCurso && (
          <div className="flex gap-1.5">
            <button type="button" disabled={!estado.camaraDisponible}
              onClick={() => { setError(''); setFormulario({ consentimiento: false, usarComoFoto: !profesor && !tieneFoto }); }}
              className="px-3 py-1.5 text-xs font-semibold text-violet-700 bg-violet-50 border border-violet-200 rounded-lg hover:bg-violet-100 disabled:opacity-50 flex items-center gap-1.5">
              <ScanFace className="w-3.5 h-3.5" aria-hidden="true" /> {estado.enrolado || estado.altaDesactualizada ? 'Volver a enrolar' : 'Alta facial'}
            </button>
            {(estado.enrolado || estado.altaDesactualizada) && (
              <button type="button" onClick={borrar}
                className="px-3 py-1.5 text-xs font-semibold text-slate-500 border border-slate-200 rounded-lg hover:bg-slate-50 flex items-center gap-1.5">
                <Trash2 className="w-3.5 h-3.5" aria-hidden="true" /> Borrar datos faciales
              </button>
            )}
          </div>
        )}
      </div>

      {formulario && !enCurso && (
        <div className="space-y-2 border-t border-slate-100 pt-2">
          <label className="flex items-start gap-2 text-sm text-slate-700">
            <input type="checkbox" className="mt-1" checked={formulario.consentimiento}
              onChange={(e) => setFormulario({ ...formulario, consentimiento: e.target.checked })} />
            <span>
              {textos.quien} <b>firmó el consentimiento por escrito</b> para usar su cara {textos.para} (dato biométrico, Ley
              25.326). Es optativo: si no lo firma, {textos.sinFirma}.
            </span>
          </label>
          {!profesor && (
            <label className="flex items-start gap-2 text-sm text-slate-700">
              <input type="checkbox" className="mt-1" checked={formulario.usarComoFoto}
                onChange={(e) => setFormulario({ ...formulario, usarComoFoto: e.target.checked })} />
              <span>Usar la mejor captura como foto del socio{tieneFoto ? ' (reemplaza la que tiene)' : ''}</span>
            </label>
          )}
          <p className="text-xs text-slate-500">
            Pedile que se pare frente a la cámara de recepción, cerca y de frente, con buena luz. Las capturas se toman solas.
            {estado.camaraApagada && ' La cámara está apagada: se prende solo para el alta y después se vuelve a apagar (no reconoce a nadie).'}
          </p>
          <div className="flex gap-1.5">
            <button type="button" onClick={empezar} disabled={!formulario.consentimiento || empezando} className={botonPrimario}>
              {empezando ? <Loader2 className="w-4 h-4 animate-spin" /> : <ScanFace className="w-4 h-4" />} Empezar el alta
            </button>
            <button type="button" onClick={() => { setFormulario(null); setError(''); }} className={botonSecundario}>Cancelar</button>
          </div>
        </div>
      )}

      {enCurso && (
        <div className="border-t border-slate-100 pt-2 flex items-center gap-3" role="status" aria-live="polite">
          <Loader2 className="w-5 h-5 animate-spin text-violet-600 shrink-0" aria-hidden="true" />
          <div className="flex-1 min-w-0">
            <p className="text-sm font-semibold text-slate-800">{pedido.mensaje}</p>
            {pedido.total > 0 && (
              <div className="mt-1 flex gap-1" aria-label={`Captura ${pedido.capturas} de ${pedido.total}`}>
                {Array.from({ length: pedido.total }, (_, i) => (
                  <span key={i} className={`h-1.5 flex-1 rounded-full ${i < pedido.capturas ? 'bg-violet-500' : 'bg-slate-200'}`} />
                ))}
              </div>
            )}
          </div>
          <button type="button" onClick={cancelar} className={botonSecundario}>
            <X className="w-4 h-4" /> Cancelar
          </button>
        </div>
      )}

      {error && <p className="text-sm font-medium text-rose-700" role="alert">{error}</p>}
    </div>
  );
};

export default IngresoFacialSocio;
