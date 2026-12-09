import { useEffect, useState } from 'react';
import { ShieldAlert, ChevronDown, Loader2, Info, CheckCircle, Sparkles } from 'lucide-react';
import { obtenerJson, nombreGrupo, nombreZona, comoOracion } from './comun';

/**
 * El cuerpo de la tarjeta "Ficha médica" del constructor de rutinas, para un socio con certificado.
 *
 * A la vista queda solo lo que hace falta para decidir: las zonas a cuidar (Lumbar, Cardíaco...) y cuántos ejercicios
 * evitar. Lo demás va en "Ver detalle": lo que dice el certificado con sus palabras, el resumen, los cuidados de cada
 * condición y la lista de ejercicios. Antes estaba todo desplegado y lo mismo se leía cuatro veces.
 *
 * Los ejercicios los calcula el backend con la regla firme (GET /rutinas/socio/{id}/ejercicios-a-evitar): las
 * patologías del certificado contra las contraindicaciones de cada ejercicio, con un diccionario de sinónimos
 * ("rotuliana" es rodilla, "hipertensión" es cardíaco). Sin IA: aparece solo, al instante, y siempre da lo mismo.
 *
 * patologias y resumen: los del certificado (ya cargados por el constructor).
 * onCargados recibe un Map idEjercicio -> { riesgos, zonas } (todos, también los ocultos de una rutina vieja) para
 * marcar esos ejercicios en el buscador; null mientras carga o si falló (el constructor usa entonces su cálculo local).
 */
// Los ejercicios a evitar (borde gris) o los de precaución (borde amarillo), con la zona que los marca
const ListaEjercicios = ({ ejercicios, precaucion = false }) => (
  <ul className="space-y-1">
    {ejercicios.map((e) => (
      <li key={e.idEjercicio} title={`Por ${e.riesgos.map(comoOracion).join(', ')}`}
        className={`px-2 py-1 rounded-lg border bg-white text-sm flex items-baseline justify-between gap-2 ${precaucion ? 'border-amber-200' : 'border-slate-200'}`}>
        <span className="font-medium text-slate-800">{e.nombre}</span>
        <span className="text-xs text-slate-500 shrink-0">{nombreGrupo(e.grupoMuscular)} · {e.zonas.map(nombreZona).join(', ')}</span>
      </li>
    ))}
  </ul>
);

const subtitulo = 'text-xs text-slate-500 font-semibold uppercase tracking-wide mb-1';

// "Cardíaco: evitar aguantar la respiración..." → "Cardíaco"
const nombreAviso = (aviso) => aviso.split(':')[0];

const EjerciciosAEvitar = ({ idSocio, patologias = [], resumen = '', onCargados }) => {
  const [datos, setDatos] = useState(null);
  const [error, setError] = useState('');
  const [abierto, setAbierto] = useState(false);

  useEffect(() => {
    let vigente = true;
    setDatos(null);
    setError('');
    setAbierto(false);
    onCargados(null);
    obtenerJson(`/rutinas/socio/${idSocio}/ejercicios-a-evitar`, 'No se pudieron calcular los ejercicios a evitar.')
      .then((d) => {
        if (!vigente) return;
        setDatos(d);
        // Solo los de "evitar": los de precaución no llevan ⚠ ni piden confirmación en el buscador
        onCargados(new Map(d.ejercicios.filter((e) => !e.precaucion).map((e) => [e.idEjercicio, { riesgos: e.riesgos, zonas: e.zonas }])));
      })
      .catch((e) => { if (vigente) setError(e.message); });
    return () => { vigente = false; };
  }, [idSocio, onCargados]);

  const visibles = datos ? datos.ejercicios.filter((e) => e.visible && !e.precaucion) : [];
  const conCuidado = datos ? datos.ejercicios.filter((e) => e.visible && e.precaucion) : [];
  const zonas = datos?.zonas || [];
  const avisos = datos?.avisos || [];
  const hayDetalle = patologias.length > 0 || Boolean(resumen) || avisos.length > 0 || visibles.length + conCuidado.length > 0;

  return (
    <div className="space-y-2">
      {/* Qué cuidar: las zonas. Si no se pudieron calcular, lo que dice el certificado (nunca queda la ficha vacía) */}
      {patologias.length === 0 ? (
        <p className="flex items-center gap-2 text-emerald-700 bg-emerald-50 px-3 py-1.5 rounded-lg text-sm font-medium border border-emerald-100">
          <CheckCircle className="w-4 h-4" /> Sin patologías declaradas
        </p>
      ) : zonas.length > 0 ? (
        <div className="flex flex-wrap gap-1.5" title={patologias.join(', ')}>
          {zonas.map((z) => (
            <span key={z} className="text-xs font-bold px-2 py-0.5 rounded-lg bg-rose-50 text-rose-700 border border-rose-200">{nombreZona(z)}</span>
          ))}
        </div>
      ) : (
        <p className="text-sm text-slate-700">{patologias.join(', ')}</p>
      )}

      {error && <p className="text-sm text-rose-700">{error}</p>}
      {!datos && !error && (
        <p className="text-sm text-slate-500 flex items-center gap-1.5">
          <Loader2 className="w-4 h-4 animate-spin" /> Buscando ejercicios a evitar…
        </p>
      )}

      {/* Cuántos evitar, en un renglón */}
      {datos && patologias.length > 0 && (
        <p className="text-sm font-semibold text-slate-800 flex items-center gap-1.5">
          <ShieldAlert className={`w-4 h-4 shrink-0 ${visibles.length ? 'text-amber-600' : 'text-emerald-600'}`} />
          {visibles.length ? `${visibles.length} ${visibles.length === 1 ? 'ejercicio a evitar' : 'ejercicios a evitar'}` : 'Ningún ejercicio a evitar'}
          {conCuidado.length > 0 && <span className="font-normal text-amber-700">· {conCuidado.length} con precaución</span>}
        </p>
      )}

      {hayDetalle && (
        <button type="button" onClick={() => setAbierto(!abierto)} aria-expanded={abierto}
          className="text-xs font-semibold text-acento-700 hover:underline flex items-center gap-1 tactil:min-h-11">
          {abierto ? 'Ocultar detalle' : 'Ver detalle'}
          {!abierto && avisos.length > 0 && <span className="font-normal text-slate-500">· cuidados: {avisos.map(nombreAviso).join(', ')}</span>}
          <ChevronDown className={`w-3.5 h-3.5 shrink-0 transition-transform ${abierto ? 'rotate-180' : ''}`} />
        </button>
      )}

      {abierto && (
        <div className="pt-2 border-t border-slate-100 space-y-3">
          {patologias.length > 0 && (
            <div>
              <p className={subtitulo}>Dice el certificado</p>
              <ul className="text-sm text-slate-700 list-disc ml-4 space-y-0.5">
                {patologias.map((p) => <li key={p}>{p}</li>)}
              </ul>
            </div>
          )}
          {resumen && (
            <p className="text-sm text-slate-600 flex items-start gap-1.5">
              <Sparkles className="w-4 h-4 mt-0.5 text-violet-500 shrink-0" /> {resumen}
            </p>
          )}
          {avisos.length > 0 && (
            <div>
              <p className={subtitulo}>Cuidados</p>
              <ul className="space-y-1">
                {avisos.map((a) => (
                  <li key={a} className="text-xs text-slate-600 flex items-start gap-1.5">
                    <Info className="w-3.5 h-3.5 mt-px shrink-0 text-sky-600" /> {a}
                  </li>
                ))}
              </ul>
            </div>
          )}
          {visibles.length + conCuidado.length > 0 && (
            <div className="max-h-72 overflow-y-auto pr-1 space-y-2">
              {visibles.length > 0 && (
                <div>
                  <p className={subtitulo}>A evitar ({visibles.length})</p>
                  <ListaEjercicios ejercicios={visibles} />
                </div>
              )}
              {conCuidado.length > 0 && (
                <div>
                  <p className={subtitulo}>Con precaución ({conCuidado.length}): carga moderada y rango controlado</p>
                  <ListaEjercicios ejercicios={conCuidado} precaucion />
                </div>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
};

export default EjerciciosAEvitar;
