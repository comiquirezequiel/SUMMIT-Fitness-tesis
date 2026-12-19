import { useState } from 'react';
import { FileText, Sparkles, Check, Clock, Pencil } from 'lucide-react';
import Campo, { inputClass, botonPrimario, botonSecundario } from '../Campo';
import {
  PENDIENTE, cambiarEstadoCertificado, esPendiente, puedeCargarAptos, puedeRevisarAptos, verArchivoCertificado,
} from '../../services/certificados';
import {
  actualizarPatologiasLectura, guardarObservaciones, iniciarAnalisisCertificado, limpiarLecturaCertificado, useLecturaCertificado,
} from '../../services/ia';
import { BotonIa, ResultadoAnalisis } from '../ia/AsistenteIa';
import { formatFecha, textoVencimiento, diasHasta, usuarioActual } from '../../utils/formato';
import { confirmar } from '../../utils/confirmar';

const etiqueta = 'ml-2 text-xs font-bold px-1.5 py-0.5 rounded-sm';
const botonChico = 'px-3 py-1.5 text-xs font-semibold rounded-lg flex items-center gap-1.5 disabled:opacity-50';

/**
 * Un certificado médico ya cargado, con lo que se puede hacer con él: verlo, leerlo con la IA, corregir sus patologías,
 * aprobarlo, rechazarlo o dejarlo pendiente para que lo revise un profesor. Lo usan la ficha del socio y "Aptos a revisar".
 *
 * Revisan (aprueban, rechazan, corrigen) ADMIN, RECEPCION y PROFESOR; dejar pendiente es de ADMIN y RECEPCION.
 * Uno pendiente habilita el ingreso igual que uno vigente: lo que queda sin confirmar son sus patologías y su resumen.
 * onCambio(certificado): el certificado como quedó después de cada cambio.
 */
const CertificadoItem = ({ idSocio, nombreSocio, rutaOrigen, certificado: c, esActual, estadoIa, onCambio }) => {
  const usuario = usuarioActual();
  const revisa = puedeRevisarAptos(usuario);
  const carga = puedeCargarAptos(usuario);
  const lectura = useLecturaCertificado(c.idCertificado);
  const analisis = lectura?.analisis || null;         // { datos, patologias (editables antes de guardar) }
  const analizando = Boolean(lectura?.analizando);
  const iniciadoEn = lectura?.iniciadoEn || null;
  const [rechazo, setRechazo] = useState(null);       // { motivo } mientras se escribe por qué se rechaza
  const [correccion, setCorreccion] = useState(null); // { patologias, resumen } mientras se corrigen a mano
  const [ocupado, setOcupado] = useState(false);
  const [errorAccion, setErrorAccion] = useState('');
  const error = errorAccion || lectura?.error || '';

  const pendiente = esPendiente(c);
  const rechazado = c.estadoLegal === 'RECHAZADO';
  const vencido = diasHasta(c.fechaVencimiento) < 0;

  // Un cambio por vez: mientras se guarda uno, los botones quedan deshabilitados
  const hacer = async (accion) => {
    setOcupado(true);
    setErrorAccion('');
    try {
      await accion();
    } catch (err) {
      setErrorAccion(err.message);
    } finally {
      setOcupado(false);
    }
  };

  const cambiarEstado = (estado, motivo, confirmaApto) => hacer(async () => {
    onCambio(await cambiarEstadoCertificado(idSocio, c.idCertificado, estado, motivo, confirmaApto));
    setRechazo(null);
  });

  const aprobar = async () => {
    const pregunta = pendiente
      ? '¿Aprobar este certificado? Quedan confirmadas sus patologías y su resumen.'
      : '¿Volver a aprobar este certificado? Vuelve a habilitar el ingreso hasta su vencimiento.';
    // Se cargó como NO APTO: aprobarlo es decir que se había leído mal
    if (c.aptoDeclarado === false) {
      if (await confirmar('Este certificado se cargó como NO APTO. ¿Confirmás que lo leíste y que el médico SÍ autoriza la actividad física?', { confirmar: 'Sí, el médico autoriza', cancelar: 'Volver' })) {
        cambiarEstado('VIGENTE', undefined, true);
      }
      return;
    }
    if (await confirmar(pregunta, { confirmar: pendiente ? 'Aprobar certificado' : 'Volver a aprobar' })) cambiarEstado('VIGENTE');
  };

  const dejarPendiente = async () => {
    if (await confirmar('¿Dejarlo pendiente para que lo revise un profesor? El socio sigue pudiendo ingresar.', { confirmar: 'Dejar pendiente' })) cambiarEstado(PENDIENTE);
  };

  const analizar = () => {
    setCorreccion(null);
    setErrorAccion('');
    iniciarAnalisisCertificado(idSocio, c.idCertificado, {
      nombreSocio,
      rutaOrigen: rutaOrigen || (typeof window !== 'undefined' ? window.location.pathname : '/socios/aptos'),
    });
  };

  // Guarda las patologías y el resumen: los que leyó la IA (ya revisados) o los que se corrigieron a mano
  const guardar = (patologias, resumen) => hacer(async () => {
    const r = await guardarObservaciones(idSocio, c.idCertificado, patologias, resumen);
    if (!r.ok) throw new Error(r.error);
    limpiarLecturaCertificado(c.idCertificado);
    setCorreccion(null);
    onCambio(r.datos);
  });

  const verArchivo = () => hacer(() => verArchivoCertificado(idSocio, c.idCertificado));

  return (
    <div className="space-y-2">
      <div className="flex flex-col sm:flex-row sm:items-center gap-2 justify-between">
        <div className="text-sm">
          <p className="font-semibold text-slate-800">
            Emitido {formatFecha(c.fechaEmision)} · vence {formatFecha(c.fechaVencimiento)}
            {esActual && <span className={`${etiqueta} text-acento-600 bg-acento-50`}>ACTUAL</span>}
            {pendiente && <span className={`${etiqueta} text-amber-700 bg-amber-50 border border-amber-200`}>PENDIENTE</span>}
            {rechazado && <span className={`${etiqueta} text-rose-700 bg-rose-50 border border-rose-200`}>RECHAZADO</span>}
          </p>
          {pendiente && (
            <p className="text-amber-700 text-xs mt-0.5 flex items-start gap-1">
              <Clock className="w-3.5 h-3.5 mt-px shrink-0" />
              <span>
                Espera la revisión de un profesor
                {c.revisadoPorNombre ? ` · lo dejó pendiente ${c.revisadoPorNombre}` : ''}{c.fechaRevision ? ` el ${formatFecha(c.fechaRevision)}` : ''}.
                Mientras tanto habilita el ingreso.
              </span>
            </p>
          )}
          {rechazado && (
            <p className="text-rose-700 text-xs mt-0.5">
              Motivo: {c.motivoRechazo}{c.revisadoPorNombre ? ` · revisó ${c.revisadoPorNombre}` : ''}{c.fechaRevision ? ` el ${formatFecha(c.fechaRevision)}` : ''}
            </p>
          )}
          {c.estadoLegal === 'VIGENTE' && c.revisadoPorNombre && (
            <p className="text-emerald-700 text-xs mt-0.5">
              Aprobado por {c.revisadoPorNombre}{c.fechaRevision ? ` el ${formatFecha(c.fechaRevision)}` : ''}
            </p>
          )}
          <p className="text-slate-500">
            {textoVencimiento(diasHasta(c.fechaVencimiento))} · Patologías: {c.observacionesPatologias || 'ninguna'}
            {pendiente && <span className="text-amber-700"> (sin confirmar)</span>}
          </p>
          {c.resumenIa && (
            <p className="text-slate-600 mt-1 flex items-start gap-1.5">
              <Sparkles className="w-3.5 h-3.5 mt-0.5 text-violet-500 shrink-0" /> {c.resumenIa}
            </p>
          )}
        </div>
        <div className="flex flex-wrap gap-2 self-start sm:self-auto sm:justify-end">
          {revisa && (
            <BotonIa estado={estadoIa} leeCertificados cargando={analizando} iniciadoEn={iniciadoEn} className="px-3! py-1.5! text-xs!" onClick={analizar}>
              Analizar con IA
            </BotonIa>
          )}
          <button type="button" onClick={verArchivo}
            className={`${botonChico} text-acento-600 bg-acento-50 border border-acento-200 hover:bg-acento-100`}>
            <FileText className="w-3.5 h-3.5" /> Ver archivo
          </button>
          {revisa && !rechazado && (
            <button type="button" disabled={ocupado}
              onClick={() => { limpiarLecturaCertificado(c.idCertificado); setCorreccion({ patologias: c.observacionesPatologias || '', resumen: c.resumenIa || '' }); }}
              className={`${botonChico} text-slate-600 border border-slate-200 hover:bg-slate-50`}>
              <Pencil className="w-3.5 h-3.5" /> Corregir
            </button>
          )}
          {revisa && pendiente && (
            <button type="button" onClick={aprobar} disabled={ocupado}
              className={`${botonChico} text-white bg-exito hover:bg-exito-oscuro`}>
              <Check className="w-3.5 h-3.5" /> Aprobar
            </button>
          )}
          {carga && c.estadoLegal === 'VIGENTE' && !vencido && (
            <button type="button" onClick={dejarPendiente} disabled={ocupado}
              title="Para que lo lea un profesor o decida si la lectura de la IA es correcta. El socio sigue pudiendo ingresar"
              className={`${botonChico} text-amber-700 border border-amber-200 hover:bg-amber-50`}>
              <Clock className="w-3.5 h-3.5" /> Dejar pendiente
            </button>
          )}
          {revisa && !rechazado && (
            <button type="button" onClick={() => setRechazo({ motivo: '' })} disabled={ocupado}
              className={`${botonChico} text-rose-700 border border-rose-200 hover:bg-rose-50`}>
              Rechazar
            </button>
          )}
          {revisa && rechazado && (
            <button type="button" onClick={aprobar} disabled={ocupado}
              className={`${botonChico} text-emerald-700 border border-emerald-200 hover:bg-emerald-50`}>
              Volver a aprobar
            </button>
          )}
        </div>
      </div>

      {rechazo && (
        <div className="p-3 rounded-lg border border-rose-200 bg-rose-50/50 space-y-2">
          <p className="text-xs font-semibold text-slate-700">
            ¿Por qué se rechaza? Deja de habilitar el ingreso (si tiene otro certificado vigente, sigue entrando con ese).
          </p>
          <input autoFocus value={rechazo.motivo} maxLength={200} placeholder="Ej.: ilegible, no corresponde al socio, sin firma del médico"
            onChange={e => setRechazo({ motivo: e.target.value })} className={inputClass} />
          <div className="flex gap-2">
            <button type="button" onClick={() => cambiarEstado('RECHAZADO', rechazo.motivo)} disabled={ocupado || rechazo.motivo.trim().length < 5}
              className={`${botonChico} text-white bg-rose-600 hover:bg-rose-700`}>
              Confirmar rechazo
            </button>
            <button type="button" onClick={() => setRechazo(null)}
              className={`${botonChico} text-slate-600 border border-slate-200 hover:bg-white`}>
              Cancelar
            </button>
          </div>
        </div>
      )}

      {correccion && (
        <div className="p-3 rounded-lg border border-slate-200 bg-slate-50 space-y-2">
          <Campo label="Patologías e indicaciones (separadas por coma)">
            <input autoFocus value={correccion.patologias} maxLength={500} placeholder="Ninguna"
              onChange={e => setCorreccion({ ...correccion, patologias: e.target.value })} className={inputClass} />
          </Campo>
          <Campo label="Resumen para el profesor" ayuda="Lo ve el profesor al armar la rutina del socio.">
            <textarea rows={2} value={correccion.resumen} maxLength={1000}
              onChange={e => setCorreccion({ ...correccion, resumen: e.target.value })} className={inputClass} />
          </Campo>
          <div className="flex justify-end gap-2">
            <button type="button" onClick={() => setCorreccion(null)} className={botonSecundario}>Cancelar</button>
            <button type="button" onClick={() => guardar(correccion.patologias, correccion.resumen)} disabled={ocupado} className={botonPrimario}>
              Guardar
            </button>
          </div>
        </div>
      )}

      {error && <p className="text-sm text-rose-700">{error}</p>}

      {/* La lectura de la IA, con un campo para corregir las patologías antes de guardarlas (supervisión humana) */}
      {analisis && (
        <ResultadoAnalisis analisis={analisis.datos} acciones={<>
          <Campo label="Patologías e indicaciones a guardar (separadas por coma)" className="w-full">
            <input value={analisis.patologias} onChange={e => actualizarPatologiasLectura(c.idCertificado, e.target.value)} className={inputClass} />
          </Campo>
          <button type="button" onClick={() => limpiarLecturaCertificado(c.idCertificado)} className={botonSecundario}>Descartar</button>
          <button type="button" onClick={() => guardar(analisis.patologias, analisis.datos.resumen)} disabled={ocupado} className={botonPrimario}>
            Guardar en la ficha
          </button>
        </>} />
      )}
    </div>
  );
};

export default CertificadoItem;
