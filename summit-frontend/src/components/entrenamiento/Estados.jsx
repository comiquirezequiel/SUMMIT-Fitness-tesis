import { Loader2, Inbox, AlertTriangle, X, RefreshCw } from 'lucide-react';
import { AVISOS } from '../avisos';

// Estados de carga, vacío, error y avisos de las pantallas de entrenamiento

export const Cargando = ({ texto = 'Cargando...' }) => (
  <div className="p-5 text-center text-slate-500 text-sm flex items-center justify-center gap-2 aparece-tarde" role="status" data-cargando>
    <Loader2 className="w-4 h-4 animate-spin" /> {texto}
  </div>
);

// accion: { texto, onClick } para que el vacío no sea un callejón sin salida ("Limpiar filtros", "Nueva rutina")
export const Vacio = ({ icono: Icono = Inbox, titulo, children, accion }) => (
  <div className="p-5 text-center text-slate-500">
    <Icono className="w-9 h-9 mx-auto mb-2 text-slate-300" aria-hidden="true" />
    <p className="font-semibold text-slate-600">{titulo}</p>
    {children && <div className="text-sm mt-1">{children}</div>}
    {accion && (
      <button type="button" onClick={accion.onClick}
        className="mt-3 inline-flex items-center gap-1.5 px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-acento-700 border border-acento-200 rounded-lg hover:bg-acento-50">
        {accion.texto}
      </button>
    )}
  </div>
);

export const ErrorCaja = ({ mensaje, onReintentar }) => (
  <div className="p-4 text-center bg-rose-50 text-rose-700 rounded-xl border border-rose-100" role="alert">
    <AlertTriangle className="w-7 h-7 mx-auto mb-2 opacity-60" />
    <p className="text-sm font-medium">{mensaje}</p>
    {onReintentar && (
      <button onClick={onReintentar}
        className="mt-2 inline-flex items-center gap-1.5 px-3 py-1.5 tactil:min-h-11 tactil:px-4 text-sm font-semibold bg-white border border-rose-200 rounded-lg hover:bg-rose-100">
        <RefreshCw className="w-3.5 h-3.5" /> Reintentar
      </button>
    )}
  </div>
);

export const Aviso = ({ tipo = 'info', children, onCerrar, className = '' }) => {
  const { clase, Icono } = AVISOS[tipo] || AVISOS.info;
  return (
    <div className={`flex items-start gap-2.5 p-3 rounded-xl border text-sm ${clase} ${className}`}
      role={tipo === 'error' ? 'alert' : 'status'}>
      <Icono className="w-4 h-4 mt-0.5 shrink-0" />
      <div className="flex-1 min-w-0">{children}</div>
      {onCerrar && (
        // En el celular y la tablet, 44 px para el dedo sin agrandar el aviso (los márgenes negativos lo compensan)
        <button onClick={onCerrar} className="p-0.5 tactil:p-3.5 tactil:-m-3 rounded-sm hover:bg-black/5 shrink-0" aria-label="Cerrar aviso">
          <X className="w-4 h-4" />
        </button>
      )}
    </div>
  );
};
