import { useState, useEffect, useCallback } from 'react';
import { Upload, HeartPulse, Wallet, User, LogIn, Camera, Trash2, Pencil } from 'lucide-react';
import Modal from '../Modal';
import Campo, { inputClass, botonPrimario, botonSecundario } from '../Campo';
import FotoSocio from './FotoSocio';
import CapturaFoto from './CapturaFoto';
import { apiFetch } from '../../services/api';
import { subirFotoSocio, quitarFotoSocio } from '../../services/fotos';
import DebitoSocio from '../debito/DebitoSocio';
import CongelamientoSocio from './CongelamientoSocio';
import IngresoFacialSocio from './IngresoFacialSocio';
import CertificadoItem from './CertificadoItem';
import { subirCertificado, validarArchivoApto } from '../../services/certificados';
import { analizarArchivo } from '../../services/ia';
import { useEstadoIa, BotonIa, ResultadoAnalisis, AvisoIaNoDisponible } from '../ia/AsistenteIa';
import { formatFecha, formatFechaHora, textoVencimiento, diasHasta, edad, hoyIso } from '../../utils/formato';
import { confirmar } from '../../utils/confirmar';
import { notificar } from '../../utils/notificar';

const Dato = ({ label, valor }) => (
  <div>
    <p className="text-xs font-semibold uppercase tracking-wide text-slate-500">{label}</p>
    <p className="text-sm text-slate-800 font-medium wrap-break-word">{valor || '—'}</p>
  </div>
);

const Seccion = ({ icon: Icon, titulo, children }) => (
  <section className="space-y-3">
    <h4 className="text-sm font-bold text-slate-700 flex items-center gap-2 border-b border-slate-100 pb-2">
      <Icon className="w-4 h-4 text-acento-500" /> {titulo}
    </h4>
    {children}
  </section>
);

/**
 * Ficha del socio: datos, membresía, certificados médicos (con carga de uno nuevo) y últimos ingresos.
 */
// onEditar: botón "Editar datos" abajo a la izquierda (del otro lado de Cerrar) para ir a editar al socio
const FichaSocioModal = ({ socio, onClose, onActualizado, puedeEditar, onEditar }) => {
  const [certificados, setCertificados] = useState([]);
  const [ingresos, setIngresos] = useState([]);
  // pendiente: quien lo carga no decide si está bien y lo deja para que lo revise un profesor (el socio entra igual)
  const APTO_VACIO = { archivo: null, fechaEmision: '', patologias: '', resumenIa: '', pendiente: false, noApto: false };
  const [nuevoApto, setNuevoApto] = useState(APTO_VACIO);
  const [subiendo, setSubiendo] = useState(false);
  const [mensaje, setMensaje] = useState(null); // solo lo que falta completar del apto (lo demás va a utils/notificar)
  // Asistente de IA en la carga nueva: { datos, patologias (editables antes de usarlas) }. Los certificados ya
  // cargados tienen cada uno su lectura (CertificadoItem)
  const estadoIa = useEstadoIa();
  const [analisis, setAnalisis] = useState(null);
  const [analizando, setAnalizando] = useState(false);
  const [errorIa, setErrorIa] = useState('');
  // Foto: la versión local se actualiza al sacar o quitar la foto, sin esperar a que se recargue la lista
  const [fotoVersion, setFotoVersion] = useState(socio.fotoVersion ?? null);
  const [sacandoFoto, setSacandoFoto] = useState(false);
  const [errorFoto, setErrorFoto] = useState('');

  const guardarFoto = async (foto) => {
    const r = await subirFotoSocio(socio.idSocio, foto);
    if (r.ok) {
      setFotoVersion(r.fotoVersion);
      setErrorFoto('');
      setSacandoFoto(false);
      onActualizado?.();
    }
    return r;
  };

  // El alta facial guardó la mejor captura como foto del socio: se lee la versión nueva
  const releerFoto = async () => {
    const res = await apiFetch(`/socios/${socio.idSocio}`).catch(() => null);
    if (res?.ok) setFotoVersion((await res.json()).fotoVersion ?? null);
    onActualizado?.();
  };

  const quitarFoto = async () => {
    if (!await confirmar('¿Quitar la foto? Recepción deja de verla en cada ingreso.', { confirmar: 'Quitar foto' })) return;
    const r = await quitarFotoSocio(socio.idSocio);
    if (r.ok) {
      setFotoVersion(null);
      setErrorFoto('');
      onActualizado?.();
    } else {
      setErrorFoto(r.error);
    }
  };

  // Un certificado cambió (se aprobó, se rechazó, quedó pendiente o se corrigieron sus patologías)
  const alCambiarCertificado = (actualizado) => {
    setCertificados(lista => lista.map(c => (c.idCertificado === actualizado.idCertificado ? actualizado : c)));
    onActualizado?.();
  };

  const cargar = useCallback(async () => {
    const [resCert, resIngresos] = await Promise.all([
      apiFetch(`/socios/${socio.idSocio}/certificados`),
      puedeEditar ? apiFetch(`/asistencia/historial/${socio.idSocio}`) : Promise.resolve(null),
    ]);
    if (resCert.ok) setCertificados(await resCert.json());
    if (resIngresos?.ok) setIngresos((await resIngresos.json()).slice(0, 6));
  }, [socio.idSocio, puedeEditar]);

  useEffect(() => { cargar(); }, [cargar]);

  // Lee con la IA el archivo elegido para cargar (con el DNI del socio, para el control de identidad)
  const analizar = async () => {
    setAnalisis(null);
    setErrorIa('');
    setAnalizando(true);
    const r = await analizarArchivo(nuevoApto.archivo, socio.dni,
      parcial => setAnalisis({ datos: parcial, patologias: parcial.observacionesSugeridas || '' }));
    setAnalizando(false);
    if (r.ok) setAnalisis({ datos: r.datos, patologias: r.datos.observacionesSugeridas || '' });
    else { setAnalisis(null); setErrorIa(r.error); }   // sin la lectura parcial a medias
  };

  // La lectura completa el formulario (se guarda al subir el certificado)
  const usarEnCargaNueva = () => {
    setNuevoApto(prev => ({ ...prev, fechaEmision: analisis.datos.fechaEmision || prev.fechaEmision,
      patologias: analisis.patologias, resumenIa: analisis.datos.resumen || '',
      // Se lee mal: queda pendiente para que lo revise un profesor (se puede destildar)
      pendiente: prev.pendiente || analisis.datos.revisionRecomendada === true,
      // La lectura dice NO APTO: queda tildado (se puede destildar si se leyó mal)
      noApto: analisis.datos.apto === false }));
    setAnalisis(null);
  };

  const cargarApto = async (e) => {
    e.preventDefault();
    const errorArchivo = validarArchivoApto(nuevoApto.archivo);
    if (errorArchivo) return setMensaje({ tipo: 'error', texto: errorArchivo });
    if (!nuevoApto.fechaEmision) return setMensaje({ tipo: 'error', texto: 'Indicá la fecha de emisión' });

    setSubiendo(true);
    setMensaje(null);
    const resultado = await subirCertificado(socio.idSocio, nuevoApto.archivo, nuevoApto.fechaEmision,
      nuevoApto.patologias, nuevoApto.resumenIa, nuevoApto.pendiente, nuevoApto.noApto);
    setSubiendo(false);
    if (resultado.ok) {
      setNuevoApto(APTO_VACIO);
      if (resultado.certificado.estadoLegal === 'RECHAZADO') {
        notificar.alerta('Certificado guardado como NO APTO: quedó rechazado y no habilita el ingreso.');
      } else {
        notificar.exito(`Certificado cargado: vence el ${formatFecha(resultado.certificado.fechaVencimiento)}`
          + (resultado.certificado.estadoLegal === 'PENDIENTE_REVISION' ? '. Quedó pendiente de revisión por un profesor.' : '.'));
      }
      cargar();
      onActualizado();
    } else {
      notificar.error(resultado.error);
    }
  };

  const anios = edad(socio.fechaNacimiento);

  // El certificado que rige para el ingreso: el de vencimiento más lejano que no fue rechazado (igual que el backend)
  const idQueRige = certificados
    .filter(c => c.estadoLegal !== 'RECHAZADO')
    .reduce((mejor, c) => (!mejor || c.fechaVencimiento > mejor.fechaVencimiento ? c : mejor), null)?.idCertificado;

  return (
    <Modal titulo={socio.nombreCompleto} subtitulo={`DNI ${socio.dni} · socio desde ${formatFecha(socio.fechaCreacion)}`}
      onClose={onClose} ancho="max-w-3xl" pie={(
        <>
          {puedeEditar && onEditar && (
            <button onClick={onEditar} className={`${botonPrimario} mr-auto`}>
              <Pencil className="w-4 h-4" /> Editar datos del socio
            </button>
          )}
          <button onClick={onClose} className={botonSecundario}>Cerrar</button>
        </>
      )}>
      <div className="space-y-4">
        <Seccion icon={User} titulo="Datos personales">
          <div className="flex flex-col sm:flex-row gap-3">
            {/* Foto: la ve recepción en cada ingreso */}
            <div className="flex sm:flex-col items-center gap-3 shrink-0">
              <FotoSocio idSocio={socio.idSocio} fotoVersion={fotoVersion} nombre={socio.nombreCompleto}
                className="w-28 h-28 rounded-xl" texto="text-xl" />
              {puedeEditar && (
                <div className="flex sm:flex-col gap-2">
                  <button onClick={() => setSacandoFoto(true)}
                    className="px-3 py-1.5 text-xs font-semibold text-acento-600 bg-acento-50 border border-acento-200 rounded-lg hover:bg-acento-100 flex items-center justify-center gap-1.5">
                    <Camera className="w-3.5 h-3.5" /> {fotoVersion ? 'Cambiar foto' : 'Sacar foto'}
                  </button>
                  {fotoVersion && (
                    <button onClick={quitarFoto}
                      className="px-3 py-1.5 text-xs font-semibold text-slate-500 border border-slate-200 rounded-lg hover:bg-slate-50 flex items-center justify-center gap-1.5">
                      <Trash2 className="w-3.5 h-3.5" /> Quitar
                    </button>
                  )}
                </div>
              )}
            </div>
            <div className="flex-1 min-w-0 space-y-3">
              <div className="grid grid-cols-2 md:grid-cols-3 gap-3">
                {/* El profesor recibe la ficha sin contacto ni domicilio (SocioResponseDTO.paraEntrenamiento) */}
                {puedeEditar && <Dato label="Email" valor={socio.email} />}
                {puedeEditar && <Dato label="Teléfono" valor={socio.telefono} />}
                <Dato label="Nacimiento" valor={socio.fechaNacimiento && `${formatFecha(socio.fechaNacimiento)} (${anios} años)`} />
                <Dato label="Género" valor={socio.genero} />
                {puedeEditar && <Dato label="Domicilio" valor={[socio.domicilio, socio.ciudad].filter(Boolean).join(', ')} />}
                <Dato label="Objetivo" valor={socio.objetivo} />
              </div>
              {socio.observaciones && <p className="text-sm text-slate-600 bg-slate-50 rounded-lg p-3">{socio.observaciones}</p>}
            </div>
          </div>
          {errorFoto && <p className="text-sm font-medium text-rose-700">{errorFoto}</p>}
        </Seccion>
        {sacandoFoto && (
          <CapturaFoto nombre={socio.nombreCompleto} onListo={guardarFoto} onCerrar={() => setSacandoFoto(false)} />
        )}

        <Seccion icon={Wallet} titulo="Membresía">
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            <Dato label="Plan" valor={socio.planActual} />
            <Dato label="Vencimiento" valor={socio.vencimientoMembresia && `${formatFecha(socio.vencimientoMembresia)} (${textoVencimiento(diasHasta(socio.vencimientoMembresia))})`} />
            <Dato label="Estado" valor={socio.congeladaHasta ? `Congelada hasta el ${formatFecha(socio.congeladaHasta)}` : socio.membresiaAlDia ? 'Al día' : 'Vencida o sin plan'} />
            <Dato label="Descuento habitual" valor={socio.descuentoHabitual || 'Sin descuento'} />
          </div>
          {puedeEditar && <CongelamientoSocio socio={socio} onCambio={onActualizado} />}
          {puedeEditar && <DebitoSocio socio={socio} />}
          {puedeEditar && <IngresoFacialSocio socio={socio} tieneFoto={Boolean(fotoVersion)} onFotoNueva={releerFoto} />}
        </Seccion>

        <Seccion icon={HeartPulse} titulo="Certificados médicos">
          {certificados.length === 0 ? (
            <p className="text-sm text-slate-500">No tiene certificados cargados.</p>
          ) : (
            <ul className="divide-y divide-slate-100 border border-slate-200 rounded-lg">
              {certificados.map((c) => (
                <li key={c.idCertificado} className="p-3">
                  <CertificadoItem idSocio={socio.idSocio} nombreSocio={socio.nombreCompleto}
                    certificado={c} esActual={c.idCertificado === idQueRige}
                    estadoIa={estadoIa} onCambio={alCambiarCertificado} />
                </li>
              ))}
            </ul>
          )}

          {puedeEditar && <AvisoIaNoDisponible estado={estadoIa} leeCertificados />}
          {puedeEditar && (
            <form onSubmit={cargarApto} className="bg-slate-50 border border-slate-200 rounded-lg p-3 space-y-3">
              <p className="text-sm font-semibold text-slate-700">Cargar nuevo certificado</p>
              <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                <Campo label="Archivo (PDF o imagen)" className="md:col-span-3">
                  <label className="flex items-center gap-3 px-3 py-1.5 border border-dashed border-slate-300 rounded-lg cursor-pointer bg-white hover:bg-slate-50">
                    <Upload className="w-4 h-4 text-slate-400" />
                    <span className="text-sm text-slate-600 truncate">{nuevoApto.archivo ? nuevoApto.archivo.name : 'Seleccionar archivo...'}</span>
                    <input type="file" accept=".pdf,image/jpeg,image/png,image/webp" className="hidden"
                      onChange={e => { setNuevoApto({ ...nuevoApto, archivo: e.target.files[0] || null, resumenIa: '' }); setAnalisis(null); }} />
                  </label>
                </Campo>
                {nuevoApto.archivo && (
                  <div className="md:col-span-3 space-y-2">
                    <BotonIa estado={estadoIa} leeCertificados cargando={analizando} onClick={analizar}>
                      Leer el certificado con IA
                    </BotonIa>
                    {errorIa && <p className="text-sm text-rose-700">{errorIa}</p>}
                    {analisis && (
                      <ResultadoAnalisis analisis={analisis.datos} acciones={<>
                        <Campo label="Patologías e indicaciones a guardar (separadas por coma)" className="w-full">
                          <input value={analisis.patologias} onChange={e => setAnalisis({ ...analisis, patologias: e.target.value })} className={inputClass} />
                        </Campo>
                        <button type="button" onClick={() => setAnalisis(null)} className={botonSecundario}>Descartar</button>
                        <button type="button" onClick={usarEnCargaNueva} className={botonPrimario}>Usar estos datos</button>
                      </>} />
                    )}
                    {nuevoApto.resumenIa && !analisis && (
                      <p className="text-xs text-violet-700">Se va a guardar el resumen de la IA: {nuevoApto.resumenIa}</p>
                    )}
                  </div>
                )}
                <Campo label="Fecha de emisión">
                  <input type="date" max={hoyIso()} value={nuevoApto.fechaEmision}
                    onChange={e => setNuevoApto({ ...nuevoApto, fechaEmision: e.target.value })} className={inputClass} />
                </Campo>
                <Campo label="Patologías e indicaciones (separadas por coma)" className="md:col-span-2">
                  <input value={nuevoApto.patologias} placeholder="Ninguna"
                    onChange={e => setNuevoApto({ ...nuevoApto, patologias: e.target.value })} className={inputClass} />
                </Campo>
              </div>
              <label className="flex items-start gap-2 text-sm text-slate-700 cursor-pointer">
                <input type="checkbox" checked={nuevoApto.noApto} className="mt-0.5"
                  onChange={e => setNuevoApto({ ...nuevoApto, noApto: e.target.checked })} />
                <span>
                  El certificado dice <strong>NO APTO</strong>
                  <span className="block text-xs text-slate-500">Se guarda para que quede constancia, pero rechazado: no habilita el ingreso.</span>
                </span>
              </label>
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <label className="flex items-start gap-2 text-sm text-slate-700 cursor-pointer">
                  <input type="checkbox" checked={nuevoApto.pendiente} className="mt-0.5"
                    onChange={e => setNuevoApto({ ...nuevoApto, pendiente: e.target.checked })} />
                  <span>
                    Dejarlo pendiente para que lo revise un profesor
                    <span className="block text-xs text-slate-500">El socio puede ingresar igual. Las patologías quedan sin confirmar hasta que lo aprueben.</span>
                  </span>
                </label>
                <button type="submit" disabled={subiendo} className={`${botonPrimario} shrink-0`}>
                  <Upload className="w-4 h-4" /> {subiendo ? 'Subiendo...' : nuevoApto.pendiente ? 'Cargar y dejar pendiente' : 'Cargar certificado'}
                </button>
              </div>
            </form>
          )}
          {mensaje && (
            <p className={`text-sm font-medium ${mensaje.tipo === 'ok' ? 'text-emerald-700' : 'text-rose-700'}`}>{mensaje.texto}</p>
          )}
        </Seccion>

        {puedeEditar && (
          <Seccion icon={LogIn} titulo="Últimos ingresos">
            {ingresos.length === 0 ? (
              <p className="text-sm text-slate-500">Sin ingresos registrados.</p>
            ) : (
              <ul className="text-sm space-y-1">
                {ingresos.map(i => (
                  <li key={i.idLog}>
                    <div className="flex justify-between gap-3">
                      <span className="text-slate-600">{formatFechaHora(i.fechaHora)}</span>
                      {i.resultado === 'ANULADO' ? (
                        <span className="text-slate-500 font-medium line-through">Anulado</span>
                      ) : i.tipoEvento === 'INGRESO_EXCEPCION' ? (
                        <span className="text-amber-700 font-medium">Por excepción</span>
                      ) : (
                        <span className={i.resultado === 'PERMITIDO' ? 'text-emerald-700 font-medium' : 'text-rose-700 font-medium'}>
                          {i.resultado === 'PERMITIDO' ? 'Permitido' : i.resultado.replace('DENEGADO_', '').replaceAll('_', ' ').toLowerCase()}
                        </span>
                      )}
                    </div>
                    {i.tipoEvento === 'INGRESO_EXCEPCION' && i.resultado !== 'ANULADO' && (
                      <p className="text-xs text-slate-500 mt-0.5">
                        Autorizó {i.autorizadoPorNombre || 'recepción'}: {i.motivoExcepcion}
                      </p>
                    )}
                    {i.resultado === 'ANULADO' && (
                      <p className="text-xs text-slate-500 mt-0.5">
                        Lo anuló {i.anuladoPorNombre || 'recepción'}{i.metodo === 'FACIAL' ? ' (reconocimiento facial)' : ''}
                        {i.motivoAnulacion ? `: ${i.motivoAnulacion}` : ''}
                      </p>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </Seccion>
        )}
      </div>
    </Modal>
  );
};

export default FichaSocioModal;
