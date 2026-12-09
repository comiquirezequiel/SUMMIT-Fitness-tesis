import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Dumbbell, Plus, Pencil, Trash2, Save, Upload, Link2, AlertTriangle, Loader2, X, RotateCcw,
} from 'lucide-react';
import Modal from '../Modal';
import Campo, {
  Buscador, inputClass, botonPrimario, botonSecundario, selectorHerramienta,
} from '../Campo';
import { Aviso } from './Estados';
import { MiniaturaGif } from './SelectorEjercicio';
import MediaEjercicio from './MediaEjercicio';
import { apiFetch } from '../../services/api';
import {
  GRUPOS_MUSCULARES, coincide, enviarJson, leerError, nombreGrupo, resolverUrlMedia,
} from './comun';
import {
  ARCHIVOS_GIF_DISPONIBLES, SECTORES_POR_GRUPO, sectorPorDefecto,
} from './musculos';
import { confirmar } from '../../utils/confirmar';
import { notificar } from '../../utils/notificar';

// Las etiquetas que entiende el diccionario del backend (ZonasDelCuerpo): cada una reconoce sus sinónimos en el apto
// (CADERA: coxartrosis, prótesis de cadera; OJOS: glaucoma, retinopatía...). HERNIA es la de la pared abdominal; la
// hernia de disco cae en LUMBAR, CERVICAL o DORSAL.
const PATOLOGIAS_SUGERIDAS = ['HOMBRO', 'CERVICAL', 'DORSAL', 'LUMBAR', 'HERNIA', 'CADERA', 'RODILLA', 'TOBILLO', 'CODO',
  'MUNECA', 'CARDIACO', 'EMBARAZO', 'OSTEOPOROSIS', 'OJOS', 'EPILEPSIA',
  // Movimientos: los activan las indicaciones del médico ("evitar cargas axiales", "nada por encima de la cabeza")
  'CARGA_AXIAL', 'SOBRE_CABEZA', 'CARGA_HOMBROS', 'AGARRE', 'APOYO_MUNECA', 'FLEXION_TRONCO', 'VALSALVA',
  'SENTADILLA_PROFUNDA', 'EXTENSION_RODILLA', 'IMPACTO'];

const estadoInicialFormulario = (base = null) => {
  const grupo = base?.grupoMuscular || 'PECHO';
  return {
    idEjercicio: base?.idEjercicio ?? null,
    nombre: base?.nombre || '',
    grupoMuscular: grupo,
    svgTargetId: base?.svgTargetId || sectorPorDefecto(grupo),
    descripcion: base?.descripcion || '',
    urlMedia: base ? (base.urlMedia || resolverUrlMedia(base) || '') : '',
    patologiasContraindicadas: base?.patologiasContraindicadas || '',
  };
};

/**
 * Modal de administración del catálogo de ejercicios (ADMIN y PROFESOR, como lo permite el backend).
 * Permite agregar nuevos ejercicios, editar los existentes (nombre, descripción, GIF/imagen o URL,
 * grupo muscular, sector anatómico y patologías contraindicadas) o eliminarlos.
 */
const GestionEjerciciosModal = ({ catalogo = [], ejercicioInicial = null, onClose, onActualizado }) => {
  const [formulario, setFormulario] = useState(() => estadoInicialFormulario(ejercicioInicial));
  const [busqueda, setBusqueda] = useState('');
  const [filtroGrupo, setFiltroGrupo] = useState('');
  const [guardando, setGuardando] = useState(false);
  const [eliminandoId, setEliminandoId] = useState(null);
  const [subiendoMedia, setSubiendoMedia] = useState(false);
  const [errorPreview, setErrorPreview] = useState(false);
  const [aviso, setAviso] = useState(null);

  const archivoInputRef = useRef(null);
  const nombreInputRef = useRef(null);

  const editando = formulario.idEjercicio !== null && formulario.idEjercicio !== undefined;
  const sectoresDisponibles = SECTORES_POR_GRUPO[formulario.grupoMuscular] || [];
  const urlPreview = resolverUrlMedia(formulario.urlMedia);

  useEffect(() => {
    setErrorPreview(false);
  }, [urlPreview]);

  const patologiasActivas = useMemo(
    () => new Set(
      (formulario.patologiasContraindicadas || '')
        .split(',')
        .map((p) => p.trim().toUpperCase())
        .filter(Boolean),
    ),
    [formulario.patologiasContraindicadas],
  );

  const ejerciciosFiltrados = useMemo(
    () => catalogo.filter((e) => {
      if (filtroGrupo && e.grupoMuscular !== filtroGrupo) return false;
      return coincide(busqueda, e.nombre, nombreGrupo(e.grupoMuscular), e.descripcion, e.patologiasContraindicadas);
    }),
    [catalogo, busqueda, filtroGrupo],
  );

  const cambiarCampo = (campo, valor) => {
    setAviso(null);
    setFormulario((prev) => {
      if (campo === 'grupoMuscular') {
        const nuevosSectores = SECTORES_POR_GRUPO[valor] || [];
        const mantieneSector = nuevosSectores.some((s) => s.id === prev.svgTargetId);
        return {
          ...prev,
          grupoMuscular: valor,
          svgTargetId: mantieneSector ? prev.svgTargetId : sectorPorDefecto(valor),
        };
      }
      return { ...prev, [campo]: valor };
    });
  };

  const alternarPatologia = (etiqueta) => {
    const actual = (formulario.patologiasContraindicadas || '')
      .split(',')
      .map((p) => p.trim().toUpperCase())
      .filter(Boolean);
    const existe = actual.includes(etiqueta);
    const siguiente = existe ? actual.filter((p) => p !== etiqueta) : [...actual, etiqueta];
    cambiarCampo('patologiasContraindicadas', siguiente.join(', '));
  };

  const iniciarNuevo = () => {
    setAviso(null);
    setFormulario(estadoInicialFormulario(null));
    nombreInputRef.current?.focus();
  };

  const seleccionarParaEditar = (ejercicio) => {
    setAviso(null);
    setFormulario(estadoInicialFormulario(ejercicio));
    nombreInputRef.current?.focus();
  };

  const subirArchivoMedia = async (archivo) => {
    if (!archivo) return;
    if (archivo.size > 10 * 1024 * 1024) {
      setAviso({ tipo: 'error', texto: 'El archivo supera los 10 MB. Elegí un GIF, video o imagen más liviano.' });
      return;
    }
    setSubiendoMedia(true);
    setAviso(null);
    try {
      const formData = new FormData();
      formData.append('archivo', archivo);
      const res = await apiFetch('/ejercicios/media', { method: 'POST', body: formData });
      if (!res.ok) {
        throw new Error(await leerError(res, 'No se pudo subir el archivo.'));
      }
      const data = await res.json();
      if (data?.urlMedia) {
        setFormulario((prev) => ({ ...prev, urlMedia: data.urlMedia }));
        notificar.exito('Archivo cargado. Guardá el ejercicio para aplicar el cambio.');
      }
    } catch (e) {
      notificar.error(e.message || 'No se pudo subir el archivo.');
    } finally {
      setSubiendoMedia(false);
      if (archivoInputRef.current) archivoInputRef.current.value = '';
    }
  };

  const guardar = async (ev) => {
    ev.preventDefault();
    setAviso(null);

    const nombreLimpio = formulario.nombre.trim();
    if (!nombreLimpio) {
      setAviso({ tipo: 'error', texto: 'El nombre del ejercicio es obligatorio.' });
      nombreInputRef.current?.focus();
      return;
    }
    if (!formulario.grupoMuscular) {
      setAviso({ tipo: 'error', texto: 'Seleccioná el grupo muscular.' });
      return;
    }

    const payload = {
      nombre: nombreLimpio,
      grupoMuscular: formulario.grupoMuscular,
      svgTargetId: (formulario.svgTargetId || sectorPorDefecto(formulario.grupoMuscular) || '').trim(),
      descripcion: formulario.descripcion.trim(),
      urlMedia: formulario.urlMedia.trim(),
      patologiasContraindicadas: formulario.patologiasContraindicadas.trim(),
    };

    setGuardando(true);
    const esEdicionReal = editando && Number(formulario.idEjercicio) > 0;
    const ruta = esEdicionReal ? `/ejercicios/${formulario.idEjercicio}` : '/ejercicios';
    const metodo = esEdicionReal ? 'PUT' : 'POST';

    const r = await enviarJson(ruta, metodo, payload);
    setGuardando(false);

    if (!r.ok) {
      notificar.error(r.data?.error || (esEdicionReal ? 'No se pudo actualizar el ejercicio.' : 'No se pudo crear el ejercicio.'));
      return;
    }

    const textoExito = esEdicionReal
      ? `Ejercicio "${r.data?.nombre || nombreLimpio}" actualizado.`
      : `Ejercicio "${r.data?.nombre || nombreLimpio}" agregado al catálogo.`;

    if (!esEdicionReal) {
      setFormulario(estadoInicialFormulario(null));
    } else if (r.data) {
      setFormulario(estadoInicialFormulario(r.data));
    }

    await onActualizado?.();
    notificar.exito(textoExito);
  };

  const eliminar = async (ejercicio) => {
    if (!ejercicio) return;
    if (!await confirmar(`¿Eliminar el ejercicio "${ejercicio.nombre}" del catálogo?\n\nSi estaba incluido en alguna rutina, también se quitará de ella.`, { confirmar: 'Eliminar ejercicio' })) {
      return;
    }
    setEliminandoId(ejercicio.idEjercicio);
    setAviso(null);
    const r = await enviarJson(`/ejercicios/${ejercicio.idEjercicio}`, 'DELETE');
    setEliminandoId(null);

    if (!r.ok) {
      notificar.error(r.data?.error || 'No se pudo eliminar el ejercicio.');
      return;
    }

    if (formulario.idEjercicio === ejercicio.idEjercicio) {
      setFormulario(estadoInicialFormulario(null));
    }
    await onActualizado?.();
    notificar.exito(`Ejercicio "${ejercicio.nombre}" eliminado del catálogo.`);
  };

  return (
    <Modal
      titulo="Gestión de Ejercicios"
      subtitulo="Agregá nuevos ejercicios al catálogo, editá sus datos o GIF demostrativo, o eliminalos."
      onClose={onClose}
      ancho="max-w-6xl"
      alto="h-[92dvh]"
      pie={(
        <button type="button" onClick={onClose} className={botonSecundario}>
          Cerrar
        </button>
      )}
    >
      <div className="space-y-3">
        {aviso && (
          <Aviso tipo={aviso.tipo} onCerrar={() => setAviso(null)}>
            {aviso.texto}
          </Aviso>
        )}

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 items-start">
          {/* Columna izquierda: Formulario de alta / edición */}
          <form
            onSubmit={guardar}
            className="lg:col-span-5 bg-slate-50/70 border border-slate-200 rounded-xl p-3.5 sm:p-4 space-y-3"
          >
            <div className="flex items-center justify-between gap-2 pb-2 border-b border-slate-200">
              <div className="flex items-center gap-2 min-w-0">
                <div className={`w-7 h-7 rounded-lg flex items-center justify-center shrink-0 ${
                  editando ? 'bg-amber-100 text-amber-700' : 'bg-acento-100 text-acento-600'
                }`}>
                  {editando ? <Pencil className="w-4 h-4" /> : <Plus className="w-4 h-4" />}
                </div>
                <h4 className="text-sm font-bold text-slate-800 truncate">
                  {editando ? `Editar: ${formulario.nombre || 'Ejercicio'}` : 'Agregar nuevo ejercicio'}
                </h4>
              </div>
              {editando && (
                <button
                  type="button"
                  onClick={iniciarNuevo}
                  className="text-xs font-semibold text-acento-600 hover:text-acento-800 flex items-center gap-1 shrink-0"
                >
                  <RotateCcw className="w-3.5 h-3.5" /> Modo crear
                </button>
              )}
            </div>

            <Campo label="Nombre del ejercicio" required>
              <input
                ref={nombreInputRef}
                type="text"
                maxLength={100}
                value={formulario.nombre}
                onChange={(e) => cambiarCampo('nombre', e.target.value)}
                placeholder="Ej.: Press inclinado con mancuernas"
                disabled={guardando}
                className={inputClass}
              />
            </Campo>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <Campo label="Grupo muscular" required>
                <select
                  value={formulario.grupoMuscular}
                  onChange={(e) => cambiarCampo('grupoMuscular', e.target.value)}
                  disabled={guardando}
                  className={inputClass}
                >
                  {GRUPOS_MUSCULARES.map((g) => (
                    <option key={g} value={g}>{nombreGrupo(g)} ({g})</option>
                  ))}
                </select>
              </Campo>

              <Campo label="Sector en modelo 2D" ayuda="Músculo donde se visualiza al tocar el cuerpo.">
                <select
                  value={formulario.svgTargetId}
                  onChange={(e) => cambiarCampo('svgTargetId', e.target.value)}
                  disabled={guardando}
                  className={inputClass}
                >
                  {sectoresDisponibles.map((s) => (
                    <option key={s.id} value={s.id}>{s.titulo}</option>
                  ))}
                </select>
              </Campo>
            </div>

            <Campo label="Descripción" ayuda={`${formulario.descripcion.length}/500 caracteres`}>
              <textarea
                rows={3}
                maxLength={500}
                value={formulario.descripcion}
                onChange={(e) => cambiarCampo('descripcion', e.target.value)}
                placeholder="Explicación breve de la técnica y recorrido del ejercicio..."
                disabled={guardando}
                className={`${inputClass} resize-y`}
              />
            </Campo>

            {/* GIF / Imagen o URL */}
            <div className="space-y-2 pt-1">
              <Campo
                label="GIF, imagen o URL"
                ayuda="Pegá un enlace externo, elegí una demostración de la carpeta o subí un GIF, un video corto (WebM o MP4) o una imagen."
              >
                <div className="space-y-2">
                  <div className="relative">
                    <Link2 className="w-4 h-4 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                    <input
                      type="text"
                      maxLength={255}
                      value={formulario.urlMedia}
                      onChange={(e) => cambiarCampo('urlMedia', e.target.value)}
                      placeholder="https://... o /gym-exercises/archivo.webm"
                      disabled={guardando || subiendoMedia}
                      className={`${inputClass} pl-8 pr-8`}
                    />
                    {formulario.urlMedia && (
                      <button
                        type="button"
                        onClick={() => cambiarCampo('urlMedia', '')}
                        title="Quitar GIF o imagen"
                        className="absolute right-2 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-600 p-1"
                      >
                        <X className="w-4 h-4" />
                      </button>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      ref={archivoInputRef}
                      type="file"
                      accept="image/gif,video/webm,video/mp4,image/webp,image/png,image/jpeg"
                      className="hidden"
                      onChange={(e) => subirArchivoMedia(e.target.files?.[0])}
                    />
                    <button
                      type="button"
                      onClick={() => archivoInputRef.current?.click()}
                      disabled={guardando || subiendoMedia}
                      className={`${botonSecundario} bg-white text-xs! py-1.5!`}
                    >
                      {subiendoMedia ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Upload className="w-3.5 h-3.5 text-acento-600" />}
                      {subiendoMedia ? 'Subiendo...' : 'Subir GIF, video o imagen'}
                    </button>

                    {ARCHIVOS_GIF_DISPONIBLES.length > 0 && (
                      <select
                        value={ARCHIVOS_GIF_DISPONIBLES.some((a) => a.url === formulario.urlMedia) ? formulario.urlMedia : ''}
                        onChange={(e) => { if (e.target.value) cambiarCampo('urlMedia', e.target.value); }}
                        disabled={guardando || subiendoMedia}
                        aria-label="Elegir GIF de la carpeta gym-exercises"
                        className={`${selectorHerramienta} flex-1 min-w-44`}
                      >
                        <option value="">Elegir de gym-exercises/ ({ARCHIVOS_GIF_DISPONIBLES.length})...</option>
                        {ARCHIVOS_GIF_DISPONIBLES.map((a) => (
                          <option key={a.url} value={a.url}>{a.archivo}</option>
                        ))}
                      </select>
                    )}
                  </div>
                </div>
              </Campo>

              {/* Vista previa del GIF / Imagen */}
              <div className={`rounded-xl border overflow-hidden flex items-center justify-center ${
                urlPreview && !errorPreview
                  ? 'border-slate-200 bg-white p-2 h-40'
                  : 'border-dashed border-slate-200 bg-white/60 p-3 h-24'
              }`}>
                {urlPreview && !errorPreview ? (
                  <MediaEjercicio
                    src={urlPreview}
                    alt="Vista previa del ejercicio"
                    onError={() => setErrorPreview(true)}
                    className="max-h-full max-w-full object-contain rounded-lg"
                  />
                ) : (
                  <div className="flex items-center gap-2 text-xs text-slate-500">
                    <Dumbbell className="w-4 h-4 opacity-60 shrink-0" />
                    <span>{formulario.urlMedia ? 'No se pudo cargar la vista previa de esa URL' : 'Sin GIF o imagen seleccionada'}</span>
                  </div>
                )}
              </div>
            </div>

            {/* Patologías contraindicadas */}
            <Campo
              label="Patologías contraindicadas"
              ayuda="Etiquetas separadas por coma que activan la alerta preventiva con la ficha médica del socio."
            >
              <input
                type="text"
                maxLength={500}
                value={formulario.patologiasContraindicadas}
                onChange={(e) => cambiarCampo('patologiasContraindicadas', e.target.value)}
                placeholder="Ej.: HOMBRO, HERNIA, ~LUMBAR (con ~ es solo precaución)"
                disabled={guardando}
                className={inputClass}
              />
              <div className="flex flex-wrap gap-1.5 mt-2">
                {PATOLOGIAS_SUGERIDAS.map((pat) => {
                  const activa = patologiasActivas.has(pat);
                  return (
                    <button
                      key={pat}
                      type="button"
                      onClick={() => alternarPatologia(pat)}
                      disabled={guardando}
                      className={`px-2.5 py-1 rounded-full text-xs font-bold border transition-colors ${
                        activa
                          ? 'bg-amber-100 text-amber-900 border-amber-300'
                          : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-100'
                      }`}
                    >
                      {activa ? `✓ ${pat}` : `+ ${pat}`}
                    </button>
                  );
                })}
              </div>
            </Campo>

            <div className="flex flex-wrap items-center justify-end gap-2 pt-2 border-t border-slate-200">
              {editando && (
                <>
                  <button
                    type="button"
                    onClick={() => eliminar(formulario)}
                    disabled={guardando || eliminandoId === formulario.idEjercicio}
                    className="px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-rose-700 bg-rose-50 hover:bg-rose-100 border border-rose-200 rounded-lg transition-colors flex items-center gap-1.5 mr-auto"
                  >
                    <Trash2 className="w-4 h-4" /> Eliminar
                  </button>
                  <button
                    type="button"
                    onClick={iniciarNuevo}
                    disabled={guardando}
                    className={botonSecundario}
                  >
                    Cancelar
                  </button>
                </>
              )}
              <button
                type="submit"
                disabled={guardando || subiendoMedia}
                className={botonPrimario}
              >
                {guardando ? <Loader2 className="w-4 h-4 animate-spin" /> : <Save className="w-4 h-4" />}
                {editando ? 'Guardar cambios' : 'Agregar ejercicio'}
              </button>
            </div>
          </form>

          {/* Columna derecha: Listado de ejercicios actuales */}
          <div className="lg:col-span-7 space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              <Buscador
                valor={busqueda}
                onChange={setBusqueda}
                placeholder="Buscar por nombre, grupo o patología..."
                className="flex-1 min-w-48"
              />
              <select
                value={filtroGrupo}
                onChange={(e) => setFiltroGrupo(e.target.value)}
                aria-label="Filtrar por grupo muscular"
                className={selectorHerramienta}
              >
                <option value="">Todos los grupos ({catalogo.length})</option>
                {GRUPOS_MUSCULARES.map((g) => (
                  <option key={g} value={g}>{nombreGrupo(g)}</option>
                ))}
              </select>
              <button
                type="button"
                onClick={iniciarNuevo}
                className={botonPrimario}
              >
                <Plus className="w-4 h-4" /> Nuevo
              </button>
            </div>

            <div className="border border-slate-200 rounded-xl bg-white overflow-hidden">
              {ejerciciosFiltrados.length === 0 ? (
                <p className="p-6 text-sm text-slate-500 text-center">
                  No se encontraron ejercicios con ese filtro.
                </p>
              ) : (
                <ul className="divide-y divide-slate-100 max-h-[62dvh] overflow-y-auto">
                  {ejerciciosFiltrados.map((e) => {
                    const seleccionado = formulario.idEjercicio === e.idEjercicio;
                    const borrando = eliminandoId === e.idEjercicio;
                    return (
                      <li
                        key={e.idEjercicio}
                        className={`p-3 flex items-start gap-3 transition-colors ${
                          seleccionado ? 'bg-acento-50/70' : 'hover:bg-slate-50/80'
                        }`}
                      >
                        <MiniaturaGif ejercicio={e} tamano="w-14 h-14" />
                        <div className="flex-1 min-w-0">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <p className="font-bold text-slate-800 text-sm leading-snug">{e.nombre}</p>
                            <span className="text-[11px] font-bold uppercase px-2 py-0.5 rounded-full bg-slate-100 text-slate-600">
                              {nombreGrupo(e.grupoMuscular)}
                            </span>
                          </div>
                          {e.descripcion && (
                            <p className="text-xs text-slate-600 mt-1 line-clamp-2">{e.descripcion}</p>
                          )}
                          {e.patologiasContraindicadas && (
                            <p className="text-xs text-amber-800 mt-1 flex items-center gap-1 font-medium">
                              <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
                              Contraindicado: {e.patologiasContraindicadas.split(',').map((p) => p.trim()).join(', ')}
                            </p>
                          )}
                        </div>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => seleccionarParaEditar(e)}
                            title={`Editar ${e.nombre}`}
                            aria-label={`Editar ${e.nombre}`}
                            className="p-2 tactil:min-w-11 tactil:min-h-11 rounded-lg border border-slate-200 bg-white text-slate-600 hover:bg-acento-50 hover:text-acento-700 hover:border-acento-200 transition-colors flex items-center justify-center"
                          >
                            <Pencil className="w-4 h-4" />
                          </button>
                          <button
                            type="button"
                            onClick={() => eliminar(e)}
                            disabled={borrando}
                            title={`Eliminar ${e.nombre}`}
                            aria-label={`Eliminar ${e.nombre}`}
                            className="p-2 tactil:min-w-11 tactil:min-h-11 rounded-lg border border-slate-200 bg-white text-slate-600 hover:bg-rose-50 hover:text-rose-700 hover:border-rose-200 disabled:opacity-40 transition-colors flex items-center justify-center"
                          >
                            {borrando ? <Loader2 className="w-4 h-4 animate-spin" /> : <Trash2 className="w-4 h-4" />}
                          </button>
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>
          </div>
        </div>
      </div>
    </Modal>
  );
};

export default GestionEjerciciosModal;
