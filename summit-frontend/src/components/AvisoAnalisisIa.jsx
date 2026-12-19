import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { Check, Loader2, Sparkles, X } from 'lucide-react';
import { cancelarAnalisisActivos, suscribirAvisosIa, useLecturasIaActivas } from '../services/ia';

const VISIBLE_MS = 12_000;

/**
 * Aviso en la barra superior cuando termina un análisis de certificado médico con IA en segundo plano.
 * Tiene la misma animación y forma de cápsula que AvisoIngresos, pero en tono morado/azulado y con menos densidad:
 * muestra solo que terminó (y el nombre del socio, si está) y al tocarlo lleva directo a revisarlo.
 * Mientras un análisis sigue corriendo en segundo plano, muestra un indicador discreto "IA" girando; al pasar el
 * mouse por encima aparece un botón para cancelar el hilo del escaneo y liberar memoria.
 */
const AvisoAnalisisIa = () => {
  const [aviso, setAviso] = useState(null);
  const [leyendo, setLeyendo] = useState('');
  const [cancelando, setCancelando] = useState(false);
  const activas = useLecturasIaActivas();
  const reloj = useRef(null);
  const navigate = useNavigate();

  const ocultar = () => {
    clearTimeout(reloj.current);
    setAviso(null);
  };

  const programar = () => {
    clearTimeout(reloj.current);
    reloj.current = setTimeout(ocultar, VISIBLE_MS);
  };

  useEffect(() => suscribirAvisosIa((evento) => {
    setAviso(evento);
    clearTimeout(reloj.current);
    reloj.current = setTimeout(() => setAviso(null), VISIBLE_MS);
    const titulo = evento.ok ? 'Análisis IA listo' : 'Error en análisis IA';
    setLeyendo(evento.nombreSocio ? `${titulo}: ${evento.nombreSocio}` : titulo);
  }), []);

  useEffect(() => () => clearTimeout(reloj.current), []);

  const irAlResultado = (destino) => {
    ocultar();
    navigate(destino || '/socios/aptos');
  };

  const cancelarEscaneo = async () => {
    if (cancelando) return;
    setCancelando(true);
    setLeyendo('Análisis de IA cancelado');
    try {
      await cancelarAnalisisActivos();
    } finally {
      setCancelando(false);
    }
  };

  if (!aviso && activas.length === 0) return null;

  const primeraActiva = activas[0];

  return (
    <div className="relative flex items-center gap-2">
      <p role="status" aria-live="polite" className="sr-only">{leyendo}</p>

      {activas.length > 0 && (
        <div
          data-aviso-ia="activo"
          className="group flex items-center rounded-full text-xs font-semibold text-white bg-linear-to-r from-ia/90 to-ia-azul/90 hover:from-ia hover:to-ia-azul ring-1 ring-white/20 shadow-xs transition-colors">
          <button type="button"
            onClick={() => irAlResultado(primeraActiva?.rutaOrigen)}
            title={`Analizando certificado${primeraActiva?.nombreSocio ? ` de ${primeraActiva.nombreSocio}` : ''} con IA… Tocá para ver`}
            aria-label="Análisis de IA en curso"
            className="flex items-center gap-1.5 pl-2.5 pr-2.5 group-hover:pr-1 group-focus-within:pr-1 py-1 tactil:min-h-11 rounded-l-full transition-[padding]">
            <Loader2 className="w-3.5 h-3.5 animate-spin shrink-0" aria-hidden="true" />
            <span className="hidden sm:inline">IA</span>
            {activas.length > 1 && <span className="text-[11px] bg-white/20 rounded-full px-1">{activas.length}</span>}
          </button>
          <button type="button"
            onClick={cancelarEscaneo}
            disabled={cancelando}
            title={activas.length > 1
              ? `Cancelar ${activas.length} análisis de IA en curso y liberar memoria`
              : 'Cancelar análisis de IA y liberar memoria'}
            aria-label="Cancelar análisis de IA"
            className="overflow-hidden max-w-0 opacity-0 pointer-events-none group-hover:max-w-7 group-hover:opacity-100 group-hover:pointer-events-auto group-hover:pr-1.5 focus-visible:max-w-7 focus-visible:opacity-100 focus-visible:pointer-events-auto focus-visible:pr-1.5 transition-all duration-150 flex items-center shrink-0">
            <span className="p-0.5 rounded-full hover:bg-white/25 flex items-center justify-center">
              <X className="w-3.5 h-3.5" aria-hidden="true" />
            </span>
          </button>
        </div>
      )}

      {aviso && (
        <div key={aviso.seq}
          onMouseEnter={() => clearTimeout(reloj.current)}
          onMouseLeave={programar}
          data-aviso-ia={aviso.ok ? 'listo' : 'error'}
          className="aviso-baja aviso-anillo fixed top-14 inset-x-3 z-40 sm:relative sm:top-auto sm:inset-x-auto sm:z-auto flex items-center gap-2 sm:max-w-64 pl-1.5 pr-2 py-1 tactil:min-h-11 rounded-2xl sm:rounded-full text-white shadow-md ring-1 ring-white/25 bg-linear-to-r from-ia to-ia-azul hover:from-ia-oscuro hover:to-ia-azul-oscuro transition-colors">
          <button type="button"
            onClick={() => irAlResultado(aviso.rutaOrigen)}
            title="Tocá para ir a revisar el análisis"
            className="flex items-center gap-2 flex-1 min-w-0 text-left">
            <span className="relative w-7 h-7 rounded-full bg-white/20 shrink-0 flex items-center justify-center">
              <Sparkles className="w-3.5 h-3.5" aria-hidden="true" />
              <span className="absolute -bottom-0.5 -right-0.5 w-3.5 h-3.5 rounded-full bg-white ring-1 ring-black/10 flex items-center justify-center">
                {aviso.ok
                  ? <Check className="w-2.5 h-2.5 text-ia" strokeWidth={3.5} aria-hidden="true" />
                  : <X className="w-2.5 h-2.5 text-peligro" strokeWidth={3.5} aria-hidden="true" />}
              </span>
            </span>
            <span className="flex-1 min-w-0 leading-tight pr-0.5">
              <span className="block text-xs font-bold truncate">
                {aviso.ok ? 'Análisis IA listo' : 'Análisis IA falló'}
              </span>
              <span className="block text-xs font-medium text-white/90 truncate">
                {aviso.nombreSocio || 'Tocá para revisar'}
              </span>
            </span>
          </button>
          <button type="button"
            onClick={ocultar}
            aria-label="Cerrar aviso de IA"
            className="p-1 rounded-full hover:bg-white/20 shrink-0">
            <X className="w-3 h-3" aria-hidden="true" />
          </button>
        </div>
      )}
    </div>
  );
};

export default AvisoAnalisisIa;
