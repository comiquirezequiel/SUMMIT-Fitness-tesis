import { HeartPulse, RefreshCw, CheckCircle2 } from 'lucide-react';
import Encabezado from '../components/Encabezado';
import { botonHerramienta } from '../components/Campo';
import FotoSocio from '../components/socios/FotoSocio';
import CertificadoItem from '../components/socios/CertificadoItem';
import { useEstadoIa, AvisoIaNoDisponible } from '../components/ia/AsistenteIa';
import { useCarga } from '../hooks/useCarga';
import { esPendiente, listarAptosPendientes } from '../services/certificados';

/**
 * Aptos a revisar: los certificados médicos que recepción dejó pendientes para que los lea un profesor (no le toca
 * decidir si el apto está bien, o duda de lo que leyó la IA). Cada uno se abre, se lee con la IA, se corrige, se
 * aprueba o se rechaza acá mismo. Mientras están pendientes, los socios ingresan igual.
 * La ven el profesor, recepción y el admin: que esté pendiente no le saca la decisión a nadie.
 */
const AptosPendientes = () => {
  const estadoIa = useEstadoIa();
  const { datos: aptos, setDatos: setAptos, cargando, error, cargar } = useCarga(listarAptosPendientes, [], []);

  // Se aprobó o se rechazó: sale de la lista. Si solo se corrigieron las patologías, queda con lo nuevo
  const alCambiar = (actualizado) => setAptos(lista => lista
    .map(a => (a.certificado.idCertificado === actualizado.idCertificado ? { ...a, certificado: actualizado } : a))
    .filter(a => esPendiente(a.certificado)));

  return (
    <div className="space-y-3">
      <Encabezado titulo="Aptos a revisar" icono={HeartPulse}
        subtitulo="Certificados médicos que quedaron pendientes para que los lea un profesor. Mientras tanto, los socios pueden ingresar."
        acciones={(
          <button type="button" onClick={cargar} disabled={cargando} className={botonHerramienta}>
            <RefreshCw className={`w-3.5 h-3.5 ${cargando ? 'animate-spin' : ''}`} /> Actualizar
          </button>
        )} />

      {error && <div className="px-3 py-2 rounded-lg bg-rose-50 text-rose-700 text-sm font-medium">{error}</div>}
      <AvisoIaNoDisponible estado={estadoIa} leeCertificados />

      {!error && aptos.length === 0 ? (
        <div className="bg-white border border-slate-200 rounded-xl shadow-xs flex flex-col items-center justify-center px-3 py-10">
          <CheckCircle2 className="w-8 h-8 text-emerald-400 mb-2" />
          <p className="text-slate-600 text-sm font-medium">{cargando ? 'Cargando...' : 'No hay aptos esperando revisión'}</p>
          {!cargando && (
            <p className="text-xs text-slate-500 mt-1 text-center">
              Recepción deja un apto pendiente al cargarlo, o después, desde la ficha del socio.
            </p>
          )}
        </div>
      ) : (
        <ul className="space-y-3">
          {aptos.map(a => (
            <li key={a.certificado.idCertificado} className="bg-white border border-slate-200 rounded-xl shadow-xs p-3 space-y-3">
              <div className="flex items-center gap-2.5">
                <FotoSocio idSocio={a.idSocio} fotoVersion={a.fotoVersion} nombre={a.nombreSocio} className="w-9 h-9 rounded-full" texto="text-sm" />
                <div className="min-w-0">
                  <p className="text-sm font-bold text-slate-800 truncate">{a.nombreSocio}</p>
                  <p className="text-xs text-slate-500">DNI {a.dni}</p>
                </div>
              </div>
              <CertificadoItem idSocio={a.idSocio} nombreSocio={a.nombreSocio} rutaOrigen="/socios/aptos"
                certificado={a.certificado} estadoIa={estadoIa} onCambio={alCambiar} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
};

export default AptosPendientes;
