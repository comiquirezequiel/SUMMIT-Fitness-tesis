import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router';
import {
  UserPlus, User, Phone, Wallet, Check, X, HeartPulse, Upload, CheckCircle2, XCircle, AlertTriangle, Camera, Trash2, Info,
  ScanFace
} from 'lucide-react';
import Campo, { inputClass, botonPrimario, botonSecundario } from '../components/Campo';
import CapturaFoto from '../components/socios/CapturaFoto';
import CobroModal from '../components/socios/CobroModal';
import ComprobantePago from '../components/socios/ComprobantePago';
import { SeccionIngresoFacial, VentanaAltaFacial, useDisponibilidadFacial } from '../components/socios/AltaFacial';
import { subirFotoSocio } from '../services/fotos';
import { useEstadoIa, BotonIa, ResultadoAnalisis, AvisoIaNoDisponible } from '../components/ia/AsistenteIa';
import { apiFetch, ErrorDeRed } from '../services/api';
import { esErrorDeConexion } from '../utils/conexion';
import { subirCertificado, validarArchivoApto, MAX_MB_APTO } from '../services/certificados';
import { analizarArchivo } from '../services/ia';
import VistaCertificado from '../components/ia/VistaCertificado';
import { formatFecha, formatMoneda, hoyIso, diasHasta } from '../utils/formato';
import { GENEROS, ESTADOS_DEBITO } from '../utils/constantes';

// El alta va en una sola pantalla. El cobro no: al registrar se abre la ventana de cobro con el socio ya guardado. Si
// firmó el consentimiento para el ingreso facial, antes del cobro se abre la ventana del alta facial (la cámara necesita
// al socio ya guardado).
const FORM_INICIAL = {
  nombreCompleto: '', dni: '', genero: '', telefono: '', observaciones: '',
  // aptoPendiente: el certificado queda para que lo revise un profesor (el socio entra igual)
  archivoApto: null, fechaEmisionApto: '', patologias: '', resumenIa: '', aptoPendiente: false,
  foto: null, // JPG cuadrado de CapturaFoto: se sube después de crear al socio
  // altaFacial: firmó el consentimiento y se le hace el alta facial al registrarlo; fotoDeAltaFacial: sin foto sacada,
  // la mejor captura del alta queda como su foto
  altaFacial: false, fotoDeAltaFacial: true,
};

// Devuelve { campo: mensaje } con los errores del formulario
const validar = (form) => {
  const e = {};
  if (form.nombreCompleto.trim().length < 3) e.nombreCompleto = 'Ingresá el nombre y el apellido';
  if (!/^\d{7,15}$/.test(form.dni)) e.dni = 'Solo números, entre 7 y 15 dígitos';
  if (form.archivoApto) {
    const errorArchivo = validarArchivoApto(form.archivoApto);
    if (errorArchivo) e.archivoApto = errorArchivo;
    if (!form.fechaEmisionApto) e.fechaEmisionApto = 'Indicá la fecha de emisión';
    else if (diasHasta(form.fechaEmisionApto) > 0) e.fechaEmisionApto = 'No puede ser una fecha futura';
    else if (diasHasta(form.fechaEmisionApto) < -365) e.fechaEmisionApto = 'El certificado tiene más de 365 días: está vencido';
  }
  return e;
};

// Certificado y foto se suben con el socio ya creado: si se corta la conexión, la pantalla final lo muestra como no
// guardado. No se corta el alta, porque reintentarla chocaría con "El DNI ya se encuentra registrado".
const subirOpcional = async (subir) => {
  try {
    return await subir();
  } catch (err) {
    return { ok: false, error: esErrorDeConexion(err) ? 'No hubo respuesta del servidor' : 'No se pudo guardar' };
  }
};

const NuevoSocio = () => {
  const navigate = useNavigate();
  const [form, setForm] = useState(FORM_INICIAL);
  const [errores, setErrores] = useState({});
  const [planes, setPlanes] = useState([]);
  const [enviando, setEnviando] = useState(false);
  const [errorEnvio, setErrorEnvio] = useState('');
  const [resultado, setResultado] = useState(null); // { socio, cobro, apto, foto, facial }: el socio ya quedó guardado
  const [cobrando, setCobrando] = useState(false); // la ventana de cobro abierta
  const [verResumen, setVerResumen] = useState(false); // la pantalla final (después de cerrar la ventana de cobro)
  // Asistente de IA: lee el certificado elegido y propone fecha, patologías y un resumen
  // estadoIa: si Ollama está disponible (habilita el botón); analisisIa: la lectura recibida (null = sin lectura);
  // analizandoIa: consulta en curso (cronómetro); errorIa: mensaje si falló (ej. "Ollama no está corriendo").
  const estadoIa = useEstadoIa();
  const [analisisIa, setAnalisisIa] = useState(null);
  const [analizandoIa, setAnalizandoIa] = useState(false);
  const [errorIa, setErrorIa] = useState('');
  const [sacandoFoto, setSacandoFoto] = useState(false);
  const [urlFoto, setUrlFoto] = useState(null);
  // Si el gimnasio usa el ingreso facial y la cámara puede hacer un alta (no se pregunta mientras la ventana de la foto
  // tiene la cámara, ni con el socio ya registrado)
  const [disponibilidadFacial, revisarCamara] = useDisponibilidadFacial(sacandoFoto || Boolean(resultado));
  const conAltaFacial = form.altaFacial && Boolean(disponibilidadFacial?.habilitado);
  const [altaFacial, setAltaFacial] = useState(null); // { usarComoFoto, antesDelCobro }: la ventana del alta facial abierta

  // Vista previa de la foto sacada (la dirección blob: se libera al cambiarla)
  useEffect(() => {
    if (!form.foto) {
      setUrlFoto(null);
      return undefined;
    }
    const url = URL.createObjectURL(form.foto);
    setUrlFoto(url);
    return () => URL.revokeObjectURL(url);
  }, [form.foto]);

  useEffect(() => {
    apiFetch('/planes')
      .then(res => (res.ok ? res.json() : []))
      .then(data => setPlanes(data.filter(p => p.activo)))
      .catch(() => setPlanes([]));
  }, []);

  const update = (field, value) => {
    setForm(prev => ({ ...prev, [field]: value }));
    setErrores(prev => ({ ...prev, [field]: undefined }));
  };

  // Otro archivo: lo que la IA leyó del anterior ya no vale
  const elegirArchivoApto = (archivo) => {
    update('archivoApto', archivo);
    update('resumenIa', '');
    setAnalisisIa(null);
    setErrorIa('');
  };

  // Envía el archivo elegido + el DNI cargado (para detectar un certificado de otra persona).
  // No guarda nada: solo muestra la lectura para revisarla.
  const leerCertificadoConIa = async () => {
    setErrorIa('');
    setAnalisisIa(null);
    setAnalizandoIa(true);
    // Con la lectura PARCIAL ya se muestran los datos críticos; el resto llega solo
    const r = await analizarArchivo(form.archivoApto, form.dni, parcial => setAnalisisIa(parcial));
    setAnalizandoIa(false);
    if (r.ok) setAnalisisIa(r.datos);
    else { setAnalisisIa(null); setErrorIa(r.error); }   // sin la lectura parcial a medias
  };

  // "Usar estos datos": copia la lectura al formulario (fecha, patologías listas para la regla del Constructor
  // y resumen). El usuario todavía puede corregir los campos; todo se guarda recién al registrar el socio.
  const usarAnalisisIa = () => {
    if (analisisIa.fechaEmision) update('fechaEmisionApto', analisisIa.fechaEmision);
    update('patologias', analisisIa.observacionesSugeridas || '');
    update('resumenIa', analisisIa.resumen || '');
    // El certificado se lee mal (foto o escaneo de baja calidad) o la lectura dice NO APTO: queda pendiente para que lo
    // revise un profesor. Recepción puede destildarlo si lo comparó con el original.
    if (analisisIa.revisionRecomendada || analisisIa.apto === false) update('aptoPendiente', true);
    setAnalisisIa(null);
  };

  // Guarda al socio (con el certificado y la foto, si los hay) y abre la ventana de cobro
  const registrar = async (e) => {
    e.preventDefault();
    const errs = validar(form);
    setErrores(errs);
    if (Object.keys(errs).length > 0) {
      // El formulario es largo: el foco va al primer campo con error (y la pantalla lo muestra), así no parece que
      // "Registrar" no hizo nada
      requestAnimationFrame(() => {
        const primero = document.querySelector('form [aria-invalid="true"]');
        primero?.focus();
        primero?.scrollIntoView({ block: 'center', behavior: 'smooth' });
      });
      return;
    }
    setEnviando(true);
    setErrorEnvio('');
    try {
      // 1. Alta del socio con su perfil
      const resSocio = await apiFetch('/socios', {
        method: 'POST',
        body: JSON.stringify({
          dni: form.dni,
          nombreCompleto: form.nombreCompleto.trim().replace(/\s+/g, ' '),
          telefono: form.telefono,
          genero: form.genero,
          observaciones: form.observaciones,
        }),
      }).catch((err) => {
        // Tardó demasiado: el pedido pudo haber llegado y el socio estar creado, y reintentar daría "DNI ya registrado"
        if (err instanceof ErrorDeRed && err.tardoDemasiado) {
          throw new Error('El servidor tardó demasiado en responder y no se sabe si el socio quedó registrado. '
            + `Antes de volver a intentar, buscá el DNI ${form.dni} en la lista de socios.`);
        }
        throw err;
      });
      const datosSocio = await resSocio.json().catch(() => ({}));
      if (!resSocio.ok) {
        const detalle = datosSocio.detalles ? Object.values(datosSocio.detalles).join(' · ') : '';
        throw new Error(detalle || datosSocio.error || 'No se pudo registrar el socio');
      }

      // 2. Certificado médico (opcional)
      let apto = null;
      if (form.archivoApto) {
        apto = await subirOpcional(() => subirCertificado(datosSocio.idSocio, form.archivoApto, form.fechaEmisionApto,
          form.patologias, form.resumenIa, form.aptoPendiente));
      }

      // 3. Foto (opcional)
      let foto = null;
      if (form.foto) {
        foto = await subirOpcional(() => subirFotoSocio(datosSocio.idSocio, form.foto));
      }

      // 4. El alta facial, si firmó el consentimiento: en su ventana, que al terminar abre la del cobro
      // 5. El cobro, en su ventana (si se cierra sin cobrar, queda registrado sin plan)
      setResultado({ socio: datosSocio, cobro: null, apto, foto, facial: null });
      if (conAltaFacial) setAltaFacial({ usarComoFoto: !form.foto && form.fotoDeAltaFacial, antesDelCobro: true });
      else setCobrando(true);
    } catch (err) {
      setErrorEnvio(err.message);
    } finally {
      setEnviando(false);
    }
  };

  // facial: { ok, mensaje, aviso, conFoto } o { ok: false, error }. Antes del cobro, sigue con el cobro
  const terminarAltaFacial = (facial) => {
    const antesDelCobro = altaFacial?.antesDelCobro;
    setAltaFacial(null);
    setResultado(r => ({ ...r, facial }));
    if (antesDelCobro) setCobrando(true);
  };

  const terminarCobro = (pago) => {
    setCobrando(false);
    if (pago) setResultado(r => ({ ...r, cobro: { ok: true, pago } }));
    setVerResumen(true);
  };

  // Eligió débito automático: { debito (null si no llegó a crearse), matricula (el cobro de la matrícula, o null) }
  const terminarDebito = ({ debito, matricula }) => {
    setCobrando(false);
    // Si la matrícula se cobró en un intento anterior (se cerró antes del QR), se conserva
    setResultado(r => ({ ...r, debito, matricula: matricula || r.matricula }));
    setVerResumen(true);
  };

  const registrarOtro = () => {
    setForm(FORM_INICIAL);
    setErrores({});
    setErrorEnvio('');
    setAnalisisIa(null);
    setErrorIa('');
    setResultado(null);
    setVerResumen(false);
  };

  const ventanaAltaFacial = altaFacial && resultado && (
    <VentanaAltaFacial socio={resultado.socio} usarComoFoto={altaFacial.usarComoFoto}
      camaraApagada={disponibilidadFacial?.camaraApagada} antesDelCobro={altaFacial.antesDelCobro}
      onTerminar={terminarAltaFacial} />
  );

  // El socio recién guardado, para cobrarle (el descuento se elige ahí)
  const ventanaCobro = cobrando && resultado && (
    <CobroModal socio={resultado.socio} planes={planes}
      titulo="Cobro de la membresía"
      subtitulo={verResumen ? undefined : `${resultado.socio.nombreCompleto} ya quedó registrado. Elegí el plan que paga.`}
      textoCancelar={verResumen ? 'Cancelar' : 'Todavía no paga'}
      onClose={() => terminarCobro(null)}
      onGuardado={terminarCobro}
      conDebito={!resultado.debito} onDebito={terminarDebito} />
  );

  // --- Pantalla final: qué se registró y qué falta ---
  if (resultado && verResumen) {
    // neutro: no falta nada, es una elección del socio (por ejemplo, no usar la cara para entrar)
    const Item = ({ ok, neutro, texto, detalle, accion }) => {
      const estilo = neutro
        ? { fondo: 'bg-slate-50', icono: <Info className="w-5 h-5 text-slate-500 shrink-0" />, titulo: 'text-slate-700', texto: 'text-slate-500' }
        : ok
          ? { fondo: 'bg-emerald-50', icono: <CheckCircle2 className="w-5 h-5 text-emerald-700 shrink-0" />, titulo: 'text-emerald-800', texto: 'text-emerald-700' }
          : { fondo: 'bg-amber-50', icono: <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0" />, titulo: 'text-amber-800', texto: 'text-amber-700' };
      return (
        <li className={`flex items-start gap-3 p-3 rounded-lg ${estilo.fondo}`}>
          {estilo.icono}
          <div>
            <p className={`font-semibold ${estilo.titulo}`}>{texto}</p>
            {detalle && <p className={`text-sm ${estilo.texto}`}>{detalle}</p>}
            {accion && <div className="mt-2">{accion}</div>}
          </div>
        </li>
      );
    };
    const { cobro, socio, facial, debito, matricula } = resultado;
    const reintentarAltaFacial = () => setAltaFacial({
      usarComoFoto: !resultado.foto?.ok && form.fotoDeAltaFacial, antesDelCobro: false,
    });
    const aVerificar = cobro?.ok && cobro.pago.estado === 'PENDIENTE';
    return (
      <div className="max-w-2xl mx-auto bg-white border border-slate-200 rounded-xl shadow-xs p-5 space-y-4">
        <div className="text-center">
          <div className="w-11 h-11 rounded-full bg-emerald-100 flex items-center justify-center mx-auto mb-2">
            <CheckCircle2 className="w-8 h-8 text-emerald-700" />
          </div>
          <h1 className="text-xl font-bold text-slate-800">Socio registrado</h1>
          <p className="text-slate-500">{socio.nombreCompleto} · DNI {socio.dni}</p>
        </div>
        <ul className="space-y-2">
          <Item ok texto="Datos del socio guardados" detalle={socio.telefono ? `Teléfono ${socio.telefono}` : 'Sin teléfono'} />
          {debito && (
            <Item ok={debito.estado === 'ACTIVO'}
                  texto={`Débito automático: ${ESTADOS_DEBITO[debito.estado]?.texto.toLowerCase() || debito.estado}`}
                  detalle={debito.estado === 'ACTIVO'
                    ? `${debito.plan} · ${formatMoneda(debito.monto)} por mes. Mercado Pago ya cobró el primer mes.`
                    : `${debito.plan} · ${formatMoneda(debito.monto)} por mes. Cuando autorice con el QR, Mercado Pago le cobra el primer mes y la membresía empieza con ese cobro. El QR y el estado están en su ficha.`} />
          )}
          {matricula && (
            <Item ok texto={`Matrícula cobrada: ${formatMoneda(matricula.monto)}`}
                  detalle="Aparte del débito automático, que cobra solo el plan." />
          )}
          {debito ? null : cobro?.ok
            ? <Item ok={!aVerificar}
                    texto={`${aVerificar ? 'Cobro a verificar' : 'Cobro registrado'}: ${cobro.pago.plan}`}
                    detalle={aVerificar
                      ? `${formatMoneda(cobro.pago.monto)} · la membresía empieza cuando un administrador confirme el pago en Caja.`
                      : `${formatMoneda(cobro.pago.monto)} · membresía paga hasta el ${formatFecha(cobro.pago.venceMembresia)}`} />
            : <Item ok={false} texto="Sin cobrar" detalle="Sin un plan pago no puede ingresar."
                    accion={<button type="button" onClick={() => setCobrando(true)} className={`${botonPrimario} inline-flex`}>
                      <Wallet className="w-4 h-4" /> Cobrar ahora
                    </button>} />}
          {resultado.apto
            ? <Item ok={resultado.apto.ok}
                    texto={resultado.apto.ok ? 'Certificado médico cargado' : 'El certificado no se cargó'}
                    detalle={resultado.apto.ok
                      ? resultado.apto.certificado.estadoLegal === 'RECHAZADO' ? 'Quedó guardado como NO APTO (rechazado): no habilita el ingreso.' : `Vence el ${formatFecha(resultado.apto.certificado.fechaVencimiento)}${resultado.apto.certificado.estadoLegal === 'PENDIENTE_REVISION' ? '. Quedó pendiente de revisión por un profesor (puede ingresar igual).' : ''}`
                      : `${resultado.apto.error}. Podés cargarlo desde la ficha del socio.`} />
            : <Item ok={false} texto="Sin certificado médico" detalle="Cargalo desde la ficha del socio: sin apto vigente no puede ingresar (Ley 5397)." />}
          {resultado.foto
            ? <Item ok={resultado.foto.ok}
                    texto={resultado.foto.ok ? 'Foto guardada' : 'La foto no se guardó'}
                    detalle={resultado.foto.ok ? 'Recepción la va a ver en cada ingreso.' : `${resultado.foto.error}. Podés sacarla desde la ficha del socio.`} />
            : facial?.conFoto
              ? <Item ok texto="Foto guardada" detalle="Es la mejor captura del alta facial. Recepción la va a ver en cada ingreso." />
              : <Item ok={false} texto="Sin foto" detalle="Sacala desde la ficha del socio: recepción la ve en cada ingreso." />}
          {facial?.ok && (
            <Item ok={!facial.aviso} texto={facial.aviso ? 'Ingreso facial listo: revisalo' : 'Ingreso facial listo'}
                  detalle={facial.aviso || 'Entra mirando la cámara de recepción. El DNI le sigue sirviendo.'} />
          )}
          {facial && !facial.ok && (
            <Item ok={false} texto="El alta facial no se hizo"
                  detalle={`${facial.error.replace(/\.?\s*$/, '')}. Mientras tanto entra con el DNI.`}
                  accion={<button type="button" onClick={reintentarAltaFacial} className={`${botonSecundario} inline-flex`}>
                    <ScanFace className="w-4 h-4" /> Hacer el alta facial
                  </button>} />
          )}
          {!facial && disponibilidadFacial?.habilitado && (
            <Item neutro texto="Sin ingreso facial"
                  detalle="Entra con el DNI. Si firma el consentimiento, el alta facial se hace desde la ficha del socio." />
          )}
        </ul>
        {cobro?.ok && (
          <div className="space-y-2">
            <h2 className="text-sm font-bold text-slate-700">Comprobante para el socio</h2>
            <ComprobantePago pago={cobro.pago} />
          </div>
        )}
        {matricula && (
          <div className="space-y-2">
            <h2 className="text-sm font-bold text-slate-700">Comprobante de la matrícula</h2>
            <ComprobantePago pago={matricula} />
          </div>
        )}
        <div className="flex flex-col sm:flex-row gap-3 justify-center">
          <button onClick={() => navigate('/socios')} className="px-4 py-1.5 bg-acento-600 hover:bg-acento-700 text-white rounded-lg text-sm font-semibold">
            Ver lista de socios
          </button>
          <button onClick={registrarOtro}
            className="px-4 py-1.5 border border-slate-200 text-slate-600 rounded-lg text-sm font-semibold hover:bg-slate-50">
            Registrar otro socio
          </button>
        </div>
        {ventanaCobro}
        {ventanaAltaFacial}
      </div>
    );
  }

  return (
    <div className="space-y-4">
      {/* Header */}
      <div className="flex justify-between items-start gap-3">
        <div>
          <h1 className="text-xl font-bold text-slate-800 flex items-center gap-2">
            <UserPlus className="w-5 h-5 text-acento-600" /> Nuevo Socio
          </h1>
          <p className="text-sm text-slate-500">
            {conAltaFacial
              ? 'Completá los datos y registralo: después siguen el alta facial y el cobro'
              : 'Completá los datos y registralo: el cobro se hace en el paso siguiente'}
          </p>
        </div>
        <button
          onClick={() => navigate('/socios')}
          className="flex items-center gap-2 text-sm text-slate-500 hover:text-slate-700 bg-white border border-slate-200 px-3 py-1.5 rounded-lg hover:bg-slate-50 transition-colors"
        >
          <X className="w-4 h-4" /> Cancelar
        </button>
      </div>

      <form onSubmit={registrar} noValidate className="bg-white border border-slate-200 rounded-xl shadow-xs p-4 md:p-5">
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          {/* Datos del socio */}
          <section className="space-y-3">
            <h2 className="text-base font-bold text-slate-800 flex items-center gap-2 border-b border-slate-100 pb-3">
              <User className="w-5 h-5 text-acento-500" /> Datos del socio
            </h2>
            {/* Foto (opcional): recepción la ve en cada ingreso */}
            <div className="flex items-center gap-3 p-3 rounded-xl border border-slate-200 bg-slate-50/60">
              <div className="w-20 h-20 rounded-xl overflow-hidden bg-acento-100 border border-acento-200 flex items-center justify-center shrink-0">
                {urlFoto
                  ? <img src={urlFoto} alt="Foto del socio" className="w-full h-full object-cover" />
                  : <Camera className="w-7 h-7 text-acento-400" />}
              </div>
              <div className="flex-1 min-w-0">
                <p className="text-sm font-semibold text-slate-700">Foto <span className="font-normal text-slate-500">(opcional)</span></p>
                {!form.foto && conAltaFacial && form.fotoDeAltaFacial && (
                  <p className="text-xs text-slate-500 mt-0.5">Si no sacás una, queda la mejor captura del alta facial.</p>
                )}
                <div className="flex gap-2 mt-2">
                  <button type="button" onClick={() => setSacandoFoto(true)}
                    className="px-3 py-1.5 text-xs font-semibold text-acento-600 bg-white border border-acento-200 rounded-lg hover:bg-acento-50 flex items-center gap-1.5">
                    <Camera className="w-3.5 h-3.5" /> {form.foto ? 'Sacar otra' : 'Sacar foto'}
                  </button>
                  {form.foto && (
                    <button type="button" onClick={() => update('foto', null)}
                      className="px-3 py-1.5 text-xs font-semibold text-slate-500 border border-slate-200 rounded-lg hover:bg-white flex items-center gap-1.5">
                      <Trash2 className="w-3.5 h-3.5" /> Quitar
                    </button>
                  )}
                </div>
              </div>
            </div>
            {sacandoFoto && (
              <CapturaFoto nombre={form.nombreCompleto.trim()}
                onListo={(foto) => { update('foto', foto); setSacandoFoto(false); }}
                onCerrar={() => setSacandoFoto(false)} />
            )}
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              <Campo label="Nombre completo" required error={errores.nombreCompleto} className="md:col-span-2">
                <input type="text" placeholder="Ej: Juan Pérez" value={form.nombreCompleto} maxLength={100} autoComplete="off"
                  onChange={e => update('nombreCompleto', e.target.value)} className={inputClass} />
              </Campo>
              <Campo label="DNI" required error={errores.dni} ayuda="Sin puntos. Es el dato que se usa para ingresar al gimnasio.">
                <input type="text" inputMode="numeric" placeholder="Ej: 38456789" value={form.dni} autoComplete="off"
                  onChange={e => update('dni', e.target.value.replace(/\D/g, ''))} className={inputClass} />
              </Campo>
              <Campo label="Teléfono">
                <div className="relative">
                  <Phone className="w-4 h-4 text-slate-300 absolute left-3 top-3" />
                  <input type="tel" placeholder="+54 9 11 1234 5678" value={form.telefono} maxLength={25}
                    onChange={e => update('telefono', e.target.value)} className={`${inputClass} pl-8`} />
                </div>
              </Campo>
              <Campo label="Género">
                <select value={form.genero} onChange={e => update('genero', e.target.value)} className={inputClass}>
                  <option value="">Seleccionar...</option>
                  {GENEROS.map(g => <option key={g} value={g}>{g}</option>)}
                </select>
              </Campo>
              <Campo label="Observaciones" className="md:col-span-2">
                <textarea rows={3} placeholder="Notas para recepción (horarios, preferencias...)" maxLength={500}
                  value={form.observaciones} onChange={e => update('observaciones', e.target.value)}
                  className={`${inputClass} resize-none`} />
              </Campo>
            </div>
          </section>

          <div className="space-y-6">
            {/* Apto médico */}
            <section className="space-y-3">
              <h2 className="text-base font-bold text-slate-800 flex items-center gap-2 border-b border-slate-100 pb-3">
                <HeartPulse className="w-5 h-5 text-acento-500" /> Certificado Médico (Apto Físico)
              </h2>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                <Campo label={`Archivo (PDF o imagen, máx. ${MAX_MB_APTO} MB)`} error={errores.archivoApto} className="md:col-span-2">
                  <label className="flex items-center gap-3 px-3 py-1.5 border border-dashed border-slate-300 rounded-lg cursor-pointer hover:bg-slate-50">
                    <Upload className="w-4 h-4 text-slate-400" />
                    <span className="text-sm text-slate-600 truncate">
                      {form.archivoApto ? form.archivoApto.name : 'Seleccionar archivo...'}
                    </span>
                    <input type="file" accept=".pdf,image/jpeg,image/png,image/webp" className="hidden"
                      onChange={e => elegirArchivoApto(e.target.files[0] || null)} />
                  </label>
                </Campo>
                {form.archivoApto && (
                  <div className="md:col-span-2 space-y-2">
                    <BotonIa estado={estadoIa} leeCertificados cargando={analizandoIa} onClick={leerCertificadoConIa}>
                      Leer el certificado con IA
                    </BotonIa>
                    <AvisoIaNoDisponible estado={estadoIa} leeCertificados />
                    {errorIa && <p className="text-sm text-rose-700">{errorIa}</p>}
                    {/* La lectura al lado del certificado original, para compararlos antes de usar los datos
                        (en pantallas angostas, el certificado queda arriba de la lectura) */}
                    {analisisIa && (
                      <div className="grid gap-3 items-start">
                        <VistaCertificado archivo={form.archivoApto} />
                        <ResultadoAnalisis analisis={analisisIa} acciones={<>
                          <button type="button" onClick={() => setAnalisisIa(null)} className={botonSecundario}>Descartar</button>
                          <button type="button" onClick={usarAnalisisIa} className={botonPrimario}>Usar estos datos</button>
                        </>} />
                      </div>
                    )}
                    {form.resumenIa && !analisisIa && (
                      <p className="text-xs text-violet-700">Se va a guardar el resumen de la IA junto con el certificado: {form.resumenIa}</p>
                    )}
                  </div>
                )}
                {form.archivoApto && (
                  <>
                    <Campo label="Fecha de emisión" required error={errores.fechaEmisionApto}>
                      <input type="date" value={form.fechaEmisionApto} max={hoyIso()}
                        onChange={e => update('fechaEmisionApto', e.target.value)} className={inputClass} />
                    </Campo>
                    <Campo label="Patologías e indicaciones" ayuda="Separadas por coma">
                      <input type="text" value={form.patologias} placeholder="Ninguna"
                        onChange={e => update('patologias', e.target.value)} className={inputClass} />
                    </Campo>
                    <label className="md:col-span-2 flex items-start gap-2 text-sm text-slate-700 cursor-pointer">
                      <input type="checkbox" checked={form.aptoPendiente} className="mt-0.5"
                        onChange={e => update('aptoPendiente', e.target.checked)} />
                      <span>Dejarlo pendiente para que lo revise un profesor</span>
                    </label>
                  </>
                )}
              </div>
            </section>

            {/* Ingreso facial (opcional, con consentimiento): el alta se hace al registrarlo */}
            <SeccionIngresoFacial disponibilidad={disponibilidadFacial} onRevisar={revisarCamara}
              activo={form.altaFacial} onActivo={(v) => update('altaFacial', v)}
              usarComoFoto={form.fotoDeAltaFacial} onUsarComoFoto={(v) => update('fotoDeAltaFacial', v)}
              tieneFoto={Boolean(form.foto)} />
          </div>
        </div>

        {errorEnvio && (
          <div className="mt-4 flex items-start gap-2 p-3 rounded-lg bg-rose-50 text-rose-700 text-sm font-medium" role="alert">
            <XCircle className="w-5 h-5 shrink-0" /> {errorEnvio}
          </div>
        )}

        <div className="flex justify-end items-center mt-6 pt-4 border-t border-slate-100">
          <button type="submit" disabled={enviando || Boolean(resultado)}
            className="flex items-center gap-2 px-4 py-1.5 bg-exito hover:bg-exito-oscuro disabled:bg-emerald-300 text-white rounded-lg text-sm font-semibold transition-colors shadow-xs">
            <Check className="w-4 h-4" />
            {enviando ? 'Registrando...' : conAltaFacial ? 'Registrar y hacer el alta facial' : 'Registrar y pasar al cobro'}
          </button>
        </div>
      </form>
      {ventanaAltaFacial}
      {ventanaCobro}
    </div>
  );
};

export default NuevoSocio;
