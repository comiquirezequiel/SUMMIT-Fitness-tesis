import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { Check, DoorOpen, IdCard, ScanFace, UserRound, UserX, X } from 'lucide-react';
import FotoSocio from './socios/FotoSocio';
import { useAvisosIngreso } from '../services/asistencia';

// Cuánto queda a la vista el aviso de un ingreso: el rojo (no pudo pasar) más, porque hay que hacer algo
const VISIBLE_MS = { verde: 12_000, rojo: 30_000 };

const titulo = (a) => (a.tipo === 'PERSONAL' ? a.detalle : a.tipo === 'DESCONOCIDO' ? 'No es socio'
  : a.permitido ? 'Puede pasar' : 'No puede pasar');
// El resumen de una línea: "Puede pasar · Le quedan 12 días de cuota"
const resumen = (a) => (a.tipo === 'PERSONAL' ? a.detalle : a.tipo === 'DESCONOCIDO' ? a.detalle
  : `${titulo(a)} · ${a.detalle}`);

// La cara del aviso: la foto del socio, o un ícono si no tiene o no se sabe quién es
const Cara = ({ aviso, className, fondo }) => {
  if (aviso.idUsuario && aviso.fotoVersion) {
    return <FotoSocio idSocio={aviso.idUsuario} fotoVersion={aviso.fotoVersion} nombre={aviso.nombre} className={className} texto="text-xs" />;
  }
  const Icono = aviso.tipo === 'DESCONOCIDO' ? UserX : UserRound;
  return (
    <span className={`${className} ${fondo} shrink-0 flex items-center justify-center`}>
      <Icono className="w-4 h-4" aria-hidden="true" />
    </span>
  );
};

// Tilde o cruz sobre la cara: pudo pasar o no
const Marca = ({ permitido }) => (
  <span className="absolute -bottom-0.5 -right-0.5 w-3.5 h-3.5 rounded-full bg-white ring-1 ring-black/10 flex items-center justify-center">
    {permitido
      ? <Check className="w-2.5 h-2.5 text-exito" strokeWidth={3.5} aria-hidden="true" />
      : <X className="w-2.5 h-2.5 text-peligro" strokeWidth={3.5} aria-hidden="true" />}
  </span>
);

/**
 * El aviso de ingresos de la barra de arriba (en lugar de la campanita): cada vez que alguien se registra en recepción,
 * por DNI o por la cámara, aparece un momento quién es, en verde si pudo pasar y en rojo si no es socio o tiene una
 * falta que no lo deja pasar. Así recepción se entera aunque esté en otra pantalla. Tocándolo (o el ícono de la
 * puerta, cuando no hay aviso) se ven los últimos ingresos de hoy.
 */
const AvisoIngresos = () => {
  const [aviso, setAviso] = useState(null); // { ...ingreso, otros: cuántos más llegaron mientras se veía, clave }
  const [abierto, setAbierto] = useState(false);
  const [leyendo, setLeyendo] = useState(''); // lo que se anuncia a los lectores de pantalla
  const reloj = useRef(null);
  const actual = useRef(null);
  const caja = useRef(null);

  const ocultar = () => {
    clearTimeout(reloj.current);
    actual.current = null;
    setAviso(null);
  };
  const programar = (a) => {
    clearTimeout(reloj.current);
    reloj.current = setTimeout(ocultar, a.permitido ? VISIBLE_MS.verde : VISIBLE_MS.rojo);
  };

  // Si llegan varios seguidos se ve el último, con cuántos más hubo ("+2"). Si recepción anula el que se está viendo,
  // desaparece: no fue un ingreso
  const historial = useAvisosIngreso(true, (nuevos) => {
    const ultimo = nuevos[nuevos.length - 1];
    const anterior = actual.current;
    const siguiente = { ...ultimo, otros: (anterior ? anterior.otros + 1 : 0) + nuevos.length - 1, clave: ultimo.seq };
    actual.current = siguiente;
    setAviso(siguiente);
    programar(siguiente);
    setLeyendo(nuevos.map((a) => `${a.nombre}: ${resumen(a)}`).join('. '));
  }, (anulados) => {
    if (actual.current && anulados.has(actual.current.idLog)) ocultar();
  });
  useEffect(() => () => clearTimeout(reloj.current), []);

  // La lista se cierra al tocar afuera o con Escape
  useEffect(() => {
    if (!abierto) return undefined;
    const alTocar = (e) => { if (!caja.current?.contains(e.target)) setAbierto(false); };
    const alTeclear = (e) => { if (e.key === 'Escape') setAbierto(false); };
    document.addEventListener('mousedown', alTocar);
    document.addEventListener('keydown', alTeclear);
    return () => {
      document.removeEventListener('mousedown', alTocar);
      document.removeEventListener('keydown', alTeclear);
    };
  }, [abierto]);

  const abrir = () => {
    ocultar();
    setAbierto((a) => !a);
  };

  return (
    <div className="relative" ref={caja}>
      <p role="status" aria-live="polite" className="sr-only">{leyendo}</p>
      {/* En el celular el aviso baja como franja debajo de la barra (en la barra no entra) y la puerta queda arriba; en
          la PC el aviso ocupa el lugar de la puerta */}
      {aviso && (
        // Con el mouse encima no se va: da tiempo a leerlo
        <button type="button" key={aviso.clave} onClick={abrir}
          onMouseEnter={() => clearTimeout(reloj.current)} onMouseLeave={() => programar(aviso)}
          title={`${aviso.hora} · ${aviso.nombre}: ${resumen(aviso)}. Tocá para ver los últimos ingresos`}
          data-aviso-ingreso={aviso.permitido ? 'verde' : 'rojo'}
          className={`aviso-baja aviso-anillo fixed top-14 inset-x-3 z-40 sm:relative sm:top-auto sm:inset-x-auto sm:z-auto flex items-center gap-2 sm:max-w-72 lg:max-w-sm pl-1 pr-2.5 py-1 tactil:min-h-11 rounded-2xl sm:rounded-full text-white text-left shadow-md ring-1 ring-white/25 ${aviso.permitido ? 'bg-exito hover:bg-exito-oscuro' : 'bg-peligro hover:bg-peligro-oscuro'}`}>
          <span className="relative shrink-0">
            <Cara aviso={aviso} className="w-7 h-7 rounded-full" fondo="bg-white/20" />
            <Marca permitido={aviso.permitido} />
          </span>
          <span className="flex-1 min-w-0 leading-tight">
            <span className="flex items-center gap-1 text-xs font-bold">
              {aviso.metodo === 'FACIAL' && <ScanFace className="w-3 h-3 shrink-0" aria-label="Por la cámara" />}
              <span className="truncate">{aviso.nombre}</span>
            </span>
            <span className="block text-xs font-medium text-white/90 truncate">{resumen(aviso)}</span>
          </span>
          {aviso.otros > 0 && (
            <span className="shrink-0 text-xs font-bold bg-white/25 rounded-full px-1.5" title={`${aviso.otros} ingresos más`}>+{aviso.otros}</span>
          )}
        </button>
      )}
      <button type="button" onClick={abrir} aria-expanded={abierto} aria-haspopup="true"
        title="Últimos ingresos" aria-label="Últimos ingresos"
        className={`relative p-1.5 tactil:min-h-11 tactil:min-w-11 flex items-center justify-center rounded-lg hover:bg-black/25 text-marca-arena hover:text-marca-crema transition-colors ${aviso ? 'sm:hidden' : ''}`}>
        <DoorOpen className="w-4 h-4" />
        {historial[0] && (
          <span className={`absolute top-0.5 right-0.5 w-2 h-2 rounded-full border border-bordo-800 ${historial[0].permitido ? 'bg-emerald-400' : 'bg-rose-500'}`} aria-hidden="true" />
        )}
      </button>

      {abierto && (
        <div className="absolute right-0 top-full mt-2 w-80 max-w-[calc(100vw-1.5rem)] bg-white border border-slate-200 rounded-xl shadow-lg z-40 overflow-hidden">
          <p className="px-3 py-2 border-b border-slate-100 text-xs font-bold uppercase tracking-wide text-slate-500">Últimos ingresos</p>
          {historial.length === 0 ? (
            <p className="px-3 py-4 text-sm text-slate-500">Todavía no se registró nadie desde que abriste el panel.</p>
          ) : (
            <ul className="max-h-80 overflow-y-auto divide-y divide-slate-100">
              {historial.map((a) => (
                <li key={a.seq} className="px-3 py-2 flex items-center gap-2.5">
                  <span className="relative shrink-0">
                    <Cara aviso={a} className="w-8 h-8 rounded-full" fondo="bg-slate-100 text-slate-500" />
                    <Marca permitido={a.permitido} />
                  </span>
                  <span className="flex-1 min-w-0">
                    <span className="flex items-center gap-1.5 text-sm font-semibold text-slate-800">
                      <span className="truncate">{a.nombre}</span>
                      {a.metodo === 'FACIAL'
                        ? <ScanFace className="w-3.5 h-3.5 shrink-0 text-violet-600" aria-label="Por la cámara" />
                        : <IdCard className="w-3.5 h-3.5 shrink-0 text-slate-400" aria-label="Por DNI" />}
                    </span>
                    <span className={`block text-xs truncate ${a.permitido ? 'text-emerald-700' : 'text-rose-700'}`}>{resumen(a)}</span>
                  </span>
                  <span className="text-xs text-slate-500 tabular-nums shrink-0">{a.hora}</span>
                </li>
              ))}
            </ul>
          )}
          <Link to="/" onClick={() => setAbierto(false)}
            className="block px-3 py-2 border-t border-slate-100 text-xs font-semibold text-acento-600 hover:bg-slate-50">
            Ver la actividad de hoy
          </Link>
        </div>
      )}
    </div>
  );
};

export default AvisoIngresos;
