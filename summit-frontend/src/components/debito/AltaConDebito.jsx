import { useEffect, useState } from 'react';
import { Wallet, Repeat, RefreshCw, CheckCircle2 } from 'lucide-react';
import Modal from '../Modal';
import Campo, { inputClass, botonPrimario, botonSecundario } from '../Campo';
import { SelectorPlan, SelectorMetodo } from '../socios/OpcionesCobro';
import ComprobantePago from '../socios/ComprobantePago';
import QrAutorizacion from './QrAutorizacion';
import { claveDeCobro, consultarMatricula, registrarMatricula } from '../../services/membresias';
import { adherirDebito, actualizarDebito } from '../../services/debitos';
import { formatFecha, formatMoneda } from '../../utils/formato';
import { ESTADOS_DEBITO, planAptoDebito } from '../../utils/constantes';

/**
 * Cómo paga la membresía en el alta: en el momento (la ventana de cobro de siempre) o con débito automático.
 * deshabilitado: ya no se puede cambiar (por ejemplo, la matrícula ya se cobró para el débito).
 */
export const ModoCobro = ({ modo, onCambiar, deshabilitado = false }) => (
  <div role="radiogroup" aria-label="Cómo paga la membresía" className="grid grid-cols-2 gap-2">
    {[
      { valor: 'cobro', texto: 'Paga ahora', detalle: 'Efectivo, transferencia, QR o tarjeta', Icono: Wallet },
      { valor: 'debito', texto: 'Débito automático', detalle: 'Mercado Pago le cobra cada mes', Icono: Repeat },
    ].map(({ valor, texto, detalle, Icono }) => {
      const elegido = modo === valor;
      return (
        <label key={valor} className={`rounded-xl border p-2.5 transition-colors has-focus-visible:ring-2 has-focus-visible:ring-acento-300 ${
          deshabilitado ? 'cursor-not-allowed opacity-60' : 'cursor-pointer'} ${
          elegido ? 'border-acento-500 bg-acento-50 ring-2 ring-acento-100' : 'border-slate-200 bg-white hover:bg-slate-50'}`}>
          <input type="radio" name="modo-cobro" value={valor} checked={elegido} disabled={deshabilitado}
            onChange={() => onCambiar(valor)} className="sr-only" />
          <span className={`flex items-center gap-2 text-sm font-semibold ${elegido ? 'text-acento-700' : 'text-slate-700'}`}>
            <Icono className={`w-4 h-4 shrink-0 ${elegido ? 'text-acento-600' : 'text-slate-400'}`} /> {texto}
          </span>
          <span className="block text-xs text-slate-500 mt-0.5">{detalle}</span>
        </label>
      );
    })}
  </div>
);

/**
 * Alta de un socio con débito automático. Mercado Pago le cobra el primer mes cuando autoriza con el QR, y después
 * cada mes; la membresía empieza con ese primer cobro. La matrícula no la cobra Mercado Pago: si corresponde, se cobra
 * acá, aparte (o se bonifica), antes de crear el QR. Si Mercado Pago falla después de cobrar la matrícula, reintentar
 * solo crea el QR: la matrícula ya no vuelve a corresponder.
 *
 * onListo({ debito, matricula }) al terminar, o al cerrar con algo ya hecho (la matrícula cobrada, el QR creado);
 * onClose si se cierra sin haber hecho nada; onCambiarModo vuelve al cobro en el momento.
 */
const AltaConDebito = ({ socio, planes, titulo, subtitulo, textoCancelar, onClose, onListo, onCambiarModo }) => {
  const aptos = planes.filter(planAptoDebito);
  const propuesto = aptos.some(p => p.idPlan === socio.idPlanActual) ? String(socio.idPlanActual)
    : aptos.length === 1 ? String(aptos[0].idPlan) : '';
  const [idPlanElegido, setIdPlanElegido] = useState('');
  const idPlan = idPlanElegido || propuesto;
  const [email, setEmail] = useState(socio.email || '');
  const [matricula, setMatricula] = useState(null); // { corresponde, motivo, monto }
  const [metodo, setMetodo] = useState('EFECTIVO');
  const [comprobante, setComprobante] = useState('');
  const [bonificar, setBonificar] = useState(false);
  // La clave de este intento de cobro de la matrícula: si se corta la conexión y se reintenta, no se cobra dos veces
  const [clave] = useState(claveDeCobro);
  const [pagoMatricula, setPagoMatricula] = useState(null);
  const [debito, setDebito] = useState(null);
  const [procesando, setProcesando] = useState(false);
  const [error, setError] = useState('');

  const leerMatricula = () => consultarMatricula(socio.idSocio)
    .then(setMatricula)
    .catch(err => setError(err.message));
  useEffect(() => {
    consultarMatricula(socio.idSocio).then(setMatricula).catch(err => setError(err.message));
  }, [socio.idSocio]);

  const cobraMatricula = Boolean(matricula?.corresponde && !bonificar && !pagoMatricula);
  const sinEmail = !socio.email && !email.trim();
  const listo = Boolean(idPlan && matricula && !sinEmail);
  const hecho = Boolean(pagoMatricula || debito);

  const crear = async (e) => {
    e.preventDefault();
    if (!listo) return;
    setProcesando(true);
    setError('');
    try {
      if (cobraMatricula) {
        setPagoMatricula(await registrarMatricula({
          idUsuario: socio.idSocio, idPlan: Number(idPlan), metodoPago: metodo, comprobante, totalMostrado: matricula.monto,
        }, clave));
      }
      setDebito(await adherirDebito({ idSocio: socio.idSocio, idPlan: Number(idPlan), emailPagador: email.trim() }));
    } catch (err) {
      setError(err.message);
      if (err.status === 409) leerMatricula(); // cambió la matrícula: se muestra la nueva
    } finally {
      setProcesando(false);
    }
  };

  const actualizar = async () => {
    setProcesando(true);
    setError('');
    try {
      setDebito(await actualizarDebito(debito.idDebito));
    } catch (err) {
      setError(err.message);
    } finally {
      setProcesando(false);
    }
  };

  const terminar = () => onListo({ debito, matricula: pagoMatricula });
  // Con la matrícula cobrada o el QR creado, cerrar no es "no hizo nada": el alta tiene que mostrarlo
  const cerrar = hecho ? terminar : onClose;

  if (debito) {
    const estado = ESTADOS_DEBITO[debito.estado];
    const cobrado = debito.estado === 'ACTIVO' && debito.ultimoCobro;
    return (
      <Modal titulo="Débito automático" subtitulo={`${socio.nombreCompleto} · ${debito.plan} · ${formatMoneda(debito.monto)} por mes`}
        onClose={cerrar} bloqueada={procesando}
        pie={<button type="button" onClick={terminar} disabled={procesando} className={botonPrimario}>Listo</button>}>
        <div className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-sm font-semibold text-slate-800">Estado en Mercado Pago</p>
            {estado && <span className={`px-2 py-0.5 rounded-full text-xs font-semibold border ${estado.clase}`}>{estado.texto}</span>}
          </div>
          {cobrado ? (
            <p className="flex items-start gap-2 p-3 rounded-xl bg-emerald-50 border border-emerald-100 text-sm text-emerald-800">
              <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" />
              Mercado Pago ya cobró el primer mes: la membresía está activa. Se renueva sola cada mes.
            </p>
          ) : (
            <>
              {debito.estado === 'PENDIENTE_AUTORIZACION' && debito.linkAutorizacion && <QrAutorizacion link={debito.linkAutorizacion} />}
              <p className="text-xs text-slate-500">
                Cuando autorice, Mercado Pago le cobra el primer mes y la membresía empieza con ese cobro. El sistema lo
                revisa solo cada hora; con "Actualizar estado" se ve en el momento.
              </p>
            </>
          )}
          <button type="button" onClick={actualizar} disabled={procesando}
            className={`${botonSecundario} inline-flex`}>
            <RefreshCw className={`w-4 h-4 ${procesando ? 'animate-spin' : ''}`} /> Actualizar estado
          </button>
          {debito.proximoCobro && <p className="text-xs text-slate-500">Próximo cobro: {formatFecha(debito.proximoCobro)}</p>}
          {pagoMatricula && (
            <div className="space-y-2 pt-1">
              <h3 className="text-sm font-bold text-slate-700">Comprobante de la matrícula</h3>
              <ComprobantePago pago={pagoMatricula} />
            </div>
          )}
          {error && <p className="text-sm text-rose-700 font-medium" role="alert">{error}</p>}
        </div>
      </Modal>
    );
  }

  const textoBoton = procesando ? 'Procesando...'
    : cobraMatricula ? `Cobrar matrícula ${formatMoneda(matricula.monto)} y mostrar el QR` : 'Crear y mostrar el QR';

  return (
    <Modal titulo={titulo} subtitulo={subtitulo} onClose={cerrar} bloqueada={procesando}
      pie={<>
        <button type="button" onClick={cerrar} disabled={procesando} className={`${botonSecundario} disabled:opacity-50`}>
          {hecho ? 'Cerrar' : textoCancelar}
        </button>
        <button type="submit" form="form-debito" disabled={procesando || !listo} className={botonPrimario}>
          <Repeat className="w-4 h-4" /> {textoBoton}
        </button>
      </>}>
      <form id="form-debito" onSubmit={crear} className="space-y-3">
        <ModoCobro modo="debito" onCambiar={onCambiarModo} deshabilitado={hecho || procesando} />

        <Campo label="Plan a debitar cada mes" required ayuda="Solo planes de 30 días o múltiplos">
          {aptos.length > 0
            ? <SelectorPlan planes={aptos} valor={idPlan} onCambiar={setIdPlanElegido} />
            : <p className="text-sm text-slate-500">No hay planes activos de 30 días o múltiplos.</p>}
        </Campo>

        <Campo label="Email de su cuenta de Mercado Pago" required={!socio.email}
          ayuda={socio.email ? 'Si es otro, escribilo' : 'No tiene email cargado: hace falta el de su cuenta de Mercado Pago'}>
          <input type="email" value={email} onChange={e => setEmail(e.target.value)} placeholder={socio.email || 'nombre@ejemplo.com'}
            className={inputClass} />
        </Campo>

        <div className="rounded-xl border border-slate-200 p-3 space-y-3">
          <p className="text-sm font-semibold text-slate-800">Matrícula</p>
          {!matricula && !error && <p className="text-sm text-slate-500">Calculando...</p>}
          {matricula && !matricula.corresponde && !pagoMatricula && (
            <p className="text-sm text-slate-500">No le corresponde matrícula.</p>
          )}
          {pagoMatricula && (
            <p className="flex items-start gap-2 text-sm text-emerald-800">
              <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" />
              Matrícula cobrada: {formatMoneda(pagoMatricula.monto)}. Falta crear el QR.
            </p>
          )}
          {matricula?.corresponde && !pagoMatricula && (
            <>
              <p className="text-sm text-slate-600">
                {matricula.motivo}: <span className="font-semibold text-slate-800">{formatMoneda(matricula.monto)}</span>.
                Mercado Pago no la cobra: se cobra acá, aparte.
              </p>
              <label className="flex items-center gap-2 text-sm text-slate-700 cursor-pointer">
                <input type="checkbox" checked={bonificar} onChange={e => setBonificar(e.target.checked)} className="w-4 h-4" />
                Bonificar la matrícula (no se cobra)
              </label>
              {!bonificar && (
                <>
                  <SelectorMetodo valor={metodo} onCambiar={v => { setMetodo(v); if (v === 'EFECTIVO') setComprobante(''); }} />
                  {metodo !== 'EFECTIVO' && (
                    <Campo label="Nro. de comprobante">
                      <input type="text" maxLength={50} value={comprobante} placeholder="Opcional"
                        onChange={e => setComprobante(e.target.value)} className={inputClass} />
                    </Campo>
                  )}
                </>
              )}
            </>
          )}
        </div>

        <p className="text-xs text-slate-500">
          Mercado Pago le cobra el primer mes cuando autoriza con el QR, y después cada mes, del dinero en cuenta o de la
          tarjeta que elija. La membresía empieza con ese primer cobro.
        </p>
        {error && <p className="text-sm text-rose-700 font-medium" role="alert">{error}</p>}
      </form>
    </Modal>
  );
};

export default AltaConDebito;
