import { AlertTriangle, CheckCircle2, Info } from 'lucide-react';

// Colores e ícono de cada tipo de aviso (el Aviso de una pantalla y los de components/Notificaciones.jsx)
export const AVISOS = {
  exito: { clase: 'bg-emerald-50 text-emerald-800 border-emerald-200', Icono: CheckCircle2 },
  error: { clase: 'bg-rose-50 text-rose-700 border-rose-200', Icono: AlertTriangle },
  alerta: { clase: 'bg-amber-50 text-amber-900 border-amber-200', Icono: AlertTriangle },
  info: { clase: 'bg-acento-50 text-acento-800 border-acento-200', Icono: Info },
};
