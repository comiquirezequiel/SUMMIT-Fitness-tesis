/**
 * Filas grises que laten mientras llega una lista, con el alto de una fila de verdad: el contenido no "salta" al
 * aparecer y se entiende que algo está cargando. Con movimiento reducido en el sistema, quedan quietas.
 */
const Esqueleto = ({ filas = 6, etiqueta = 'Cargando…' }) => (
  <div role="status" aria-label={etiqueta} className="divide-y divide-slate-100">
    {Array.from({ length: filas }, (_, i) => (
      <div key={i} className="flex items-center gap-3 px-3 py-3 motion-safe:animate-pulse">
        <div className="w-9 h-9 rounded-full bg-slate-200 shrink-0" />
        <div className="flex-1 space-y-2">
          <div className="h-3 rounded-sm bg-slate-200" style={{ width: `${55 - (i % 3) * 10}%` }} />
          <div className="h-2.5 rounded-sm bg-slate-100" style={{ width: `${30 + (i % 2) * 10}%` }} />
        </div>
        <div className="h-3 w-16 rounded-sm bg-slate-200 hidden sm:block" />
        <div className="h-3 w-20 rounded-sm bg-slate-200" />
      </div>
    ))}
  </div>
);

export default Esqueleto;
