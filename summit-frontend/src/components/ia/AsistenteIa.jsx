// React: useState guarda datos que, al cambiar, vuelven a dibujar el componente; useEffect ejecuta código
// después de dibujar (consultas, temporizadores) y permite limpiarlo al salir de la pantalla.
import { useEffect, useState } from 'react';
// Íconos de la librería lucide-react (Sparkles = el ícono "✦" que identifica todo lo que hace la IA).
import { Sparkles, Loader2, CheckCircle2, XCircle, HelpCircle, Info, AlertTriangle, ShieldAlert } from 'lucide-react';
import { estadoIa } from '../../services/ia';
import { formatFecha } from '../../utils/formato';

// Piezas del asistente de IA local (Ollama) que comparten el alta de socio, la ficha y el constructor
// Se agrupan en un solo archivo para que las tres pantallas muestren la IA exactamente igual (mismo botón,
// misma tarjeta, mismos avisos) y cualquier cambio visual se haga una sola vez.

// Estado del asistente: null mientras se consulta, después { disponible, modelo, motivo }
// Es un "hook" propio (función que empieza con "use"): encapsula la consulta para reutilizarla en cualquier pantalla.
export const useEstadoIa = () => {
  const [estado, setEstado] = useState(null);
  useEffect(() => {
    // "vigente" evita actualizar el estado si el usuario ya salió de la pantalla antes de que llegue la respuesta
    // (React avisaría de un componente desmontado).
    let vigente = true;
    estadoIa().then(e => { if (vigente) setEstado(e); });
    return () => { vigente = false; };   // limpieza al desmontar
  }, []);                                // [] = se ejecuta una sola vez, al abrir la pantalla
  return estado;
};

// Segundos desde que arrancó el análisis (el modelo local tarda entre 20 s y 1 min)
// Mostrar los segundos evita que el usuario piense que la página se colgó durante la espera.
// Si viene iniciadoEn (por ejemplo, al volver desde otra pantalla o tras F5), calcula el tiempo real transcurrido.
const calcularSegundos = (iniciadoEn) => (iniciadoEn ? Math.max(0, Math.floor((Date.now() - iniciadoEn) / 1000)) : 0);
const useCronometro = (activo, iniciadoEn) => {
  const [segundos, setSegundos] = useState(() => (activo ? calcularSegundos(iniciadoEn) : 0));
  useEffect(() => {
    if (!activo) return undefined;
    setSegundos(calcularSegundos(iniciadoEn));
    // setInterval actualiza cada 1000 ms; clearInterval lo detiene cuando termina el análisis o se cierra la pantalla.
    const id = setInterval(() => {
      setSegundos(s => (iniciadoEn ? calcularSegundos(iniciadoEn) : s + 1));
    }, 1000);
    return () => clearInterval(id);
  }, [activo, iniciadoEn]);
  return segundos;
};

// Leer un certificado anda con la IA o, sin ella, solo con el OCR (que lee los certificados legibles).
// Sugerir ejercicios necesita la IA.
const puedeUsarse = (estado, leeCertificados) => (estado ? estado.disponible || (leeCertificados && estado.ocr) : undefined);

/**
 * Botón violeta de la IA (el color violeta identifica en toda la app lo que hace el asistente).
 * - Deshabilitado si está analizando o si la IA no está disponible.
 * - leeCertificados: el botón lee un certificado, así que alcanza con el OCR si la IA no está.
 * - El "title" (texto al pasar el mouse) explica por qué no está disponible (ej. "Ollama no está corriendo").
 * - Mientras analiza, muestra un ícono girando y el cronómetro.
 * "children" es el texto que pone cada pantalla (ej. "Leer el certificado con IA").
 */
export const BotonIa = ({ onClick, cargando, iniciadoEn, estado, leeCertificados = false, children, className = '' }) => {
  const segundos = useCronometro(cargando, iniciadoEn);
  // "?." (encadenamiento opcional): si estado todavía es null, no falla, devuelve undefined.
  const disponible = puedeUsarse(estado, leeCertificados);
  return (
    <button type="button" onClick={onClick} disabled={cargando || !disponible}
      title={disponible === false ? `Asistente de IA no disponible: ${estado.motivo}` : 'Lo analiza un modelo de IA que corre en este equipo'}
      className={`inline-flex items-center justify-center gap-2 px-3 py-1.5 rounded-lg text-sm font-semibold border transition-colors
        border-violet-200 bg-violet-50 text-violet-700 hover:bg-violet-100 disabled:opacity-60 disabled:cursor-not-allowed ${className}`}>
      {cargando ? <Loader2 className="w-4 h-4 animate-spin" /> : <Sparkles className="w-4 h-4" />}
      {cargando ? `Analizando… ${segundos} s` : children}
    </button>
  );
};

// Aviso cuando Ollama no está corriendo (en lugar de esconder la función sin explicar por qué)
// Solo se muestra cuando ya se sabe que NO está disponible (estado existe y disponible es false). Si la pantalla
// lee certificados y el OCR anda, se aclara que igual se leen los certificados legibles.
export const AvisoIaNoDisponible = ({ estado, leeCertificados = false }) => (estado && !estado.disponible ? (
  <p className="text-xs text-slate-500 flex items-start gap-1.5">
    <Info className="w-3.5 h-3.5 mt-0.5 shrink-0" />
    Asistente de IA no disponible: {estado.motivo}.
    {leeCertificados && estado.ocr && ' Los certificados legibles se leen igual, sin IA; revisá las patologías.'}
  </p>
) : null);

// El resultado "apto" tiene tres valores posibles: true (apto), false (no apto) y null (el certificado no lo dice).
const Apto = ({ apto }) => {
  if (apto === true) return <span className="inline-flex items-center gap-1 text-emerald-700"><CheckCircle2 className="w-4 h-4" /> Apto</span>;
  if (apto === false) return <span className="inline-flex items-center gap-1 text-rose-700"><XCircle className="w-4 h-4" /> No apto</span>;
  return <span className="inline-flex items-center gap-1 text-slate-500"><HelpCircle className="w-4 h-4" /> No lo indica</span>;
};

/**
 * Lo que la IA leyó en el certificado, para revisar antes de usarlo.
 * acciones: botones que decide quien lo usa (ej. "Usar estos datos" / "Descartar").
 *
 * Recibe el AnalisisCertificadoDTO del backend tal cual. El orden de la tarjeta es intencional:
 * 0) el aviso de que la IA puede equivocarse (arriba: se lee antes que los datos);
 * 1) advertencias en rojo (lo más importante: otra persona, no apto, vencido, fecha imposible, sin matrícula);
 * 2) señales de un posible certificado falso, en naranja (las juzga la IA, por eso van aparte de las advertencias);
 * 3) de quién es el certificado y quién lo firma; 4) apto y fecha; 5) patologías; 6) indicaciones; 7) resumen;
 * 8) los botones de la pantalla que la usa.
 */
export const ResultadoAnalisis = ({ analisis, acciones }) => {
  // PARCIAL: ya están los datos críticos (los leyó el OCR); las patologías y las indicaciones
  // llegan solos en unos segundos. Mientras tanto no se ofrecen las acciones (usar o guardar la lectura).
  const parcial = analisis.estado === 'PARCIAL';
  return (
  <div className="rounded-xl border border-violet-200 bg-violet-50/40 p-3 space-y-3 text-sm">
    <div className="flex flex-wrap items-center justify-between gap-2">
      <p className="font-semibold text-violet-800 flex items-center gap-1.5"><Sparkles className="w-4 h-4" /> Lectura del asistente de IA</p>
      {/* Cómo se leyó (texto o imagen), qué modelo lo hizo y cuánto tardó: transparencia para el usuario. */}
      <p className="text-xs text-slate-500">
        {analisis.fuente === 'TEXTO_PDF' ? 'Texto del PDF' : analisis.fuente === 'PDF_ESCANEADO' ? 'PDF escaneado' : 'Imagen'}
        {' · '}{analisis.modelo} · {analisis.segundos} s
      </p>
    </div>
    {/* Aviso permanente, arriba de todo: se lee antes que los datos, cuando todavía no se decidió guardarlos. Son datos
        de salud que alimentan las alertas de lesión de las rutinas */}
    <p className="text-sm font-medium text-amber-800 bg-amber-50 border border-amber-200 rounded-lg px-2.5 py-1.5 flex items-start gap-1.5">
      <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" aria-hidden="true" />
      Lo propone la IA y puede equivocarse: comparalo con el certificado antes de guardarlo.
    </p>
    {/* Advertencias calculadas por el backend (no por la IA). "?." por si el campo no viniera. */}
    {analisis.advertencias?.length > 0 && (
      <ul className="rounded-lg border border-rose-200 bg-rose-50 px-3 py-1.5 space-y-1 text-rose-800 font-medium">
        {analisis.advertencias.map(a => (
          <li key={a} className="flex items-start gap-1.5"><AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" /> {a}</li>
        ))}
      </ul>
    )}
    {/* Señales de un posible certificado falso: las detecta la IA (es una opinión, no una regla exacta), por eso
        van aparte de las advertencias y lo aclaran. Naranja: llaman la atención sin confundirse con el rojo. */}
    {analisis.senalesDeAlerta?.length > 0 && (
      <div className="rounded-lg border border-orange-300 bg-orange-50 px-3 py-1.5 text-orange-900">
        <p className="font-semibold flex items-center gap-1.5"><ShieldAlert className="w-4 h-4 shrink-0" /> Posible certificado falso o no válido</p>
        <ul className="list-disc pl-6 mt-1 space-y-0.5">{analisis.senalesDeAlerta.map(s => <li key={s}>{s}</li>)}</ul>
        <p className="text-xs mt-1.5">Lo detectó la IA: verificá el certificado original o pedile uno nuevo al socio antes de guardarlo.</p>
      </div>
    )}
    {/* Nombre y DNI leídos: permiten comparar a simple vista con el socio. */}
    {(analisis.pacienteNombre || analisis.pacienteDni) && (
      <p className="text-xs text-slate-500">
        Certificado de <b className="text-slate-700">{analisis.pacienteNombre || 'nombre no legible'}</b>
        {analisis.pacienteDni && <> · DNI {analisis.pacienteDni}</>}
      </p>
    )}
    {/* Del médico solo se lee la matrícula: recepción puede compararla con el sello del certificado original.
        Si falta, lo avisa una advertencia. */}
    {analisis.medicoMatricula && (
      <p className="text-xs text-slate-500">
        Matrícula del médico: <b className="text-slate-700">{analisis.medicoMatricula}</b>
      </p>
    )}
    <div className="grid grid-cols-2 gap-3">
      <div><p className="text-xs text-slate-500">Resultado</p><p className="font-semibold"><Apto apto={analisis.apto} /></p></div>
      <div><p className="text-xs text-slate-500">Fecha de emisión</p>
        <p className="font-semibold text-slate-800">{analisis.fechaEmision ? formatFecha(analisis.fechaEmision) : 'No se pudo leer'}</p></div>
    </div>
    <div>
      <p className="text-xs text-slate-500 mb-1">Patologías</p>
      {/* "key" identifica cada elemento de una lista para que React actualice solo lo que cambia. */}
      {parcial
        ? <p className="text-violet-700 flex items-center gap-1.5"><Loader2 className="w-4 h-4 animate-spin" /> Leyendo las patologías y las indicaciones…</p>
        : analisis.patologias.length === 0
        ? <p className="text-slate-600">No menciona ninguna</p>
        : <div className="flex flex-wrap gap-1.5">{analisis.patologias.map(p => (
          <span key={p} className="px-2 py-0.5 rounded-full bg-rose-50 border border-rose-200 text-rose-700 text-xs font-medium">{p}</span>))}</div>}
    </div>
    {analisis.restricciones.length > 0 && (
      <div>
        <p className="text-xs text-slate-500 mb-1">Indicaciones del médico</p>
        <ul className="list-disc pl-5 text-slate-700 space-y-0.5">{analisis.restricciones.map(r => <li key={r}>{r}</li>)}</ul>
      </div>
    )}
    {analisis.resumen && (
      <div>
        <p className="text-xs text-slate-500 mb-1">Resumen para el profesor</p>
        <p className="text-slate-700">{analisis.resumen}</p>
      </div>
    )}
    {acciones && !parcial && <div className="flex flex-wrap justify-end gap-2">{acciones}</div>}
  </div>
  );
};
