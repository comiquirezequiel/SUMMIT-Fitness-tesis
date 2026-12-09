import { useCallback, useEffect, useState } from 'react';
import { Dumbbell, Pencil } from 'lucide-react';
import ModeloHumano from '../components/ModeloHumano';
import Modal from '../components/Modal';
import { botonPrimario } from '../components/Campo';
import GestionEjerciciosModal from '../components/entrenamiento/GestionEjerciciosModal';
import {
  cargarCatalogo, nombreGrupo, puedeEditarEntrenamiento, nombreZona, resolverUrlMedia,
} from '../components/entrenamiento/comun';
import { ejerciciosDelMusculo } from '../components/entrenamiento/musculos';
import MediaEjercicio from '../components/entrenamiento/MediaEjercicio';
import { usuarioActual } from '../utils/formato';

// "HOMBRO,MUNECA" → "Hombro, Muñeca"
const contraindicaciones = (texto) => texto.split(',').map((p) => p.trim().toUpperCase()).filter(Boolean)
  .map(nombreZona).join(', ');

// Un ejercicio del catálogo en el panel del músculo: tarjeta chica con el GIF (se agranda al tocarlo), el nombre y,
// si tiene, sus contraindicaciones como etiqueta gris (el aviso en color queda para el constructor, cuando el socio
// realmente tiene esa patología). El recuadro del GIF es blanco también en modo oscuro: los GIF tienen fondo blanco.
const EjercicioCatalogo = ({ ejercicio: e, puedeEditar, onEditar, onAmpliar }) => {
  const urlGif = resolverUrlMedia(e);
  const [errorGif, setErrorGif] = useState(false);
  const tieneGif = Boolean(urlGif && !errorGif);

  useEffect(() => {
    setErrorGif(false);
  }, [urlGif]);

  return (
    <li className="rounded-xl border border-slate-200 bg-white overflow-hidden flex flex-col">
      {tieneGif ? (
        <button
          type="button"
          onClick={() => onAmpliar(e, urlGif)}
          title="Ver más grande"
          aria-label={`Ver más grande la demostración de ${e.nombre}`}
          className="bg-[#fff] aspect-square flex items-center justify-center cursor-zoom-in"
        >
          <MediaEjercicio
            src={urlGif}
            alt={`Demostración de ${e.nombre}`}
            onError={() => setErrorGif(true)}
            perezoso
            className="w-full h-full object-contain p-1.5 select-none"
          />
        </button>
      ) : (
        <div className="aspect-square flex flex-col items-center justify-center gap-1 bg-slate-50 text-slate-500 text-xs">
          <Dumbbell className="w-5 h-5 opacity-60" />
          <span>Sin GIF</span>
        </div>
      )}
      <div className="p-2 flex-1 flex flex-col gap-1.5 border-t border-slate-100">
        <div className="flex items-start justify-between gap-1.5">
          <p className="text-sm font-semibold text-slate-800 leading-snug">{e.nombre}</p>
          {puedeEditar && (
            <button
              type="button"
              onClick={() => onEditar?.(e)}
              title={`Editar ${e.nombre}`}
              aria-label={`Editar ${e.nombre}`}
              className="p-1 rounded-md text-slate-400 hover:bg-acento-50 hover:text-acento-600 transition-colors shrink-0"
            >
              <Pencil className="w-3.5 h-3.5" />
            </button>
          )}
        </div>
        {e.descripcion && <p className="text-xs text-slate-600 leading-relaxed">{e.descripcion}</p>}
        {e.patologiasContraindicadas && (
          <span className="mt-auto self-start text-[11px] leading-tight px-1.5 py-0.5 rounded-md bg-slate-100 text-slate-500"
            title="Contraindicaciones del ejercicio (el constructor de rutinas avisa si el socio tiene alguna)">
            Contraindicado: {contraindicaciones(e.patologiasContraindicadas)}
          </span>
        )}
      </div>
    </li>
  );
};

// Grilla de dos columnas: los 3 a 5 ejercicios de un músculo entran sin bajar
const GrillaEjercicios = ({ titulo, ejercicios, ...props }) => (
  <section>
    <h3 className="text-xs font-bold uppercase tracking-wide text-slate-500 mb-1.5">{titulo}</h3>
    <ul className="grid grid-cols-2 gap-2">
      {ejercicios.map((e) => <EjercicioCatalogo key={e.idEjercicio} ejercicio={e} {...props} />)}
    </ul>
  </section>
);

const Entrenamiento = () => {
  // El catálogo lo mantienen el administrador y los profesores (igual que lo permite el backend)
  const puedeEditar = puedeEditarEntrenamiento(usuarioActual());
  const [catalogo, setCatalogo] = useState({ datos: [], cargando: true, error: '' });
  const [gestionAbierta, setGestionAbierta] = useState(false);
  const [ejercicioAEditar, setEjercicioAEditar] = useState(null);
  const [ampliado, setAmpliado] = useState(null); // { ejercicio, url }: el GIF que se ve en grande

  const recargarCatalogo = useCallback(async () => {
    try {
      const datos = await cargarCatalogo();
      setCatalogo({ datos, cargando: false, error: '' });
    } catch (e) {
      setCatalogo({ datos: [], cargando: false, error: e.message });
    }
  }, []);

  useEffect(() => {
    recargarCatalogo();
  }, [recargarCatalogo]);

  const abrirGestion = (ejercicio = null) => {
    setEjercicioAEditar(ejercicio);
    setGestionAbierta(true);
  };

  // Debajo de la explicación del músculo: los ejercicios que el gimnasio tiene cargados para él
  const ejerciciosDe = (idMusculo) => {
    if (catalogo.cargando) return <p className="text-sm text-slate-500 mt-3">Cargando el catálogo...</p>;
    if (catalogo.error) return <p className="text-sm text-rose-700 mt-3">{catalogo.error}</p>;
    const { directos, delGrupo, grupo } = ejerciciosDelMusculo(catalogo.datos, idMusculo);
    if (directos.length + delGrupo.length === 0) {
      return <p className="text-sm text-slate-500 mt-3">El catálogo del gimnasio todavía no tiene ejercicios para este músculo.</p>;
    }
    const props = { puedeEditar, onEditar: abrirGestion, onAmpliar: (e, url) => setAmpliado({ ejercicio: e, url }) };
    return (
      <div className="mt-4 space-y-4">
        {directos.length > 0 && <GrillaEjercicios titulo="En el catálogo del gimnasio" ejercicios={directos} {...props} />}
        {delGrupo.length > 0 && <GrillaEjercicios titulo={`Más de ${nombreGrupo(grupo)}`} ejercicios={delGrupo} {...props} />}
      </div>
    );
  };

  return (
    <div className="space-y-3 w-full pb-5">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="flex items-start gap-3 min-w-0">
          <div className="w-8 h-8 bg-acento-100 rounded-lg flex items-center justify-center text-acento-600 shrink-0">
            <Dumbbell className="w-5 h-5" />
          </div>
          <div className="min-w-0">
            <h1 className="text-xl font-bold text-slate-800">Catálogo de Ejercicios y Biomecánica</h1>
            <p className="text-sm text-slate-500">
              Tocá una zona del cuerpo y después el músculo para ver su función y los ejercicios del gimnasio (tocá un GIF para verlo en grande).
            </p>
          </div>
        </div>
        {puedeEditar && (
          <button
            type="button"
            onClick={() => abrirGestion(null)}
            className={`${botonPrimario} shrink-0 self-start sm:self-center`}
          >
            <Dumbbell className="w-4 h-4" /> Ejercicios
          </button>
        )}
      </div>

      {/* Modelo Humano Anatómico Completo */}
      {/* sinEjerciciosClave: los ejercicios ya los muestra el catálogo del gimnasio, abajo de la función del músculo */}
      <ModeloHumano contenidoExtra={ejerciciosDe} sinEjerciciosClave />

      {ampliado && (
        <Modal titulo={ampliado.ejercicio.nombre} subtitulo={nombreGrupo(ampliado.ejercicio.grupoMuscular)}
          onClose={() => setAmpliado(null)} ancho="max-w-md">
          <div className="bg-[#fff] rounded-lg flex items-center justify-center">
            <MediaEjercicio src={ampliado.url} alt={`Demostración de ${ampliado.ejercicio.nombre}`} className="w-full max-h-[65vh] object-contain" />
          </div>
        </Modal>
      )}

      {puedeEditar && gestionAbierta && (
        <GestionEjerciciosModal
          key={ejercicioAEditar?.idEjercicio ?? 'nuevo'}
          catalogo={catalogo.datos}
          ejercicioInicial={ejercicioAEditar}
          onClose={() => { setGestionAbierta(false); setEjercicioAEditar(null); }}
          onActualizado={recargarCatalogo}
        />
      )}
    </div>
  );
};

export default Entrenamiento;
