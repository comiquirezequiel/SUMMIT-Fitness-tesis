import { useEffect, useState } from 'react';
import { Clock, X } from 'lucide-react';
import { segundosDeSesion } from '../services/auth';

const AVISAR_DESDE = 15 * 60;   // segundos antes del vencimiento

/**
 * La sesión dura un día y, cuando vence, el primer pedido manda al login: lo que se estaba cargando (un alta de socio
 * a medio completar) se pierde. Este aviso aparece un rato antes, para terminar y guardar a tiempo.
 */
const AvisoSesion = () => {
  const [restan, setRestan] = useState(() => segundosDeSesion());
  const [cerrado, setCerrado] = useState(false);

  useEffect(() => {
    const reloj = setInterval(() => setRestan(segundosDeSesion()), 30_000);
    return () => clearInterval(reloj);
  }, []);

  if (cerrado || restan === null || restan > AVISAR_DESDE || restan <= 0) return null;
  const minutos = Math.max(1, Math.round(restan / 60));
  return (
    <div role="status" className="mb-3 px-3 py-2 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-sm flex items-start gap-2">
      <Clock className="w-4 h-4 mt-0.5 shrink-0" />
      <p className="flex-1">
        <strong>Tu sesión vence en {minutos} {minutos === 1 ? 'minuto' : 'minutos'}.</strong>{' '}
        Guardá lo que estés cargando: después vas a tener que volver a entrar con tu contraseña.
      </p>
      <button type="button" onClick={() => setCerrado(true)} aria-label="Cerrar el aviso"
        className="p-1 -m-1 tactil:p-3.5 tactil:-m-3 rounded-sm hover:bg-amber-100 shrink-0">
        <X className="w-4 h-4" />
      </button>
    </div>
  );
};

export default AvisoSesion;
