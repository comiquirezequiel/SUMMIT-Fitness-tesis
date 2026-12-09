import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import {
  User, FileText, AlertTriangle, CheckCircle2, Save, Plus, Trash2, GripVertical, Timer, Pencil, LayoutTemplate,
  ShieldAlert, Loader2, Dumbbell, CalendarPlus,
} from 'lucide-react';
import EjerciciosAEvitar from '../components/entrenamiento/EjerciciosAEvitar';
import Modal from '../components/Modal';
import { teclasDePestanas } from '../components/Pestanas';
import Campo, { inputClass, botonPrimario, botonSecundario, selectorHerramienta } from '../components/Campo';
import BuscadorSocio from '../components/entrenamiento/BuscadorSocio';
import DetalleRutina from '../components/entrenamiento/DetalleRutina';
import ParametrosEjercicio, {
  PARAMETROS_INICIALES, parametrosDe, validarParametros,
} from '../components/entrenamiento/ParametrosEjercicio';
import SelectorEjercicio, {
  MiniaturaGif, VistaPreviaGif, calcularPosicionHover,
} from '../components/entrenamiento/SelectorEjercicio';
import { Cargando, ErrorCaja, Aviso, Vacio } from '../components/entrenamiento/Estados';
import { notificar } from '../utils/notificar';
import BotonesPdf from '../components/pdf/BotonesPdf';
import { documentoRutina } from '../components/pdf/rutina';
import { PLANTILLAS, plantillaPorId, resumenPlantilla, armarDesdePlantilla } from '../components/entrenamiento/plantillas';
import {
  useSocios, obtenerJson, enviarJson, cargarCatalogo, cargarPatologias, riesgosLocales, puedeEditarEntrenamiento,
  nombreZona, comoOracion,
  nombreGrupo, formatKg, formatDescanso, seriesPorReps, DIAS_MAXIMOS,
  textoForzado,
} from '../components/entrenamiento/comun';
import { formatFecha, usuarioActual } from '../utils/formato';
import { confirmar } from '../utils/confirmar';

let ultimaClave = 0;
const nuevaClave = () => `borrador-${++ultimaClave}`;
const diaDe = (item) => item.diaNumero || 1;
const mayorDia = (items) => items.reduce((m, i) => Math.max(m, diaDe(i)), 0);
const CAMPOS_PARAMETROS = ['series', 'repeticiones', 'pesoSugeridoKg', 'descansoSegundos', 'observaciones'];
// tactil: (tailwind.config.js) en el celular y la tablet los botones van de 44 px o más
const botonIcono = 'w-8 h-8 tactil:w-11 tactil:h-11 shrink-0 rounded-lg border border-slate-200 bg-white text-slate-500 hover:bg-slate-50 hover:text-slate-700 disabled:opacity-30 disabled:hover:bg-transparent flex items-center justify-center';
const botonChico = 'px-3 py-1.5 tactil:min-h-11 tactil:px-4 text-xs tactil:text-sm font-semibold';
// El asa para arrastrar un ejercicio. touch-none: en el celular, el dedo sobre el asa arrastra en vez de deslizar la pantalla
const asaArrastre = 'w-6 h-8 tactil:w-9 tactil:h-11 -ml-1 shrink-0 rounded-md flex items-center justify-center text-slate-400 hover:text-slate-700 hover:bg-slate-100 cursor-grab active:cursor-grabbing touch-none focus-visible:outline-2 focus-visible:outline-acento-500';

// La lista con un ejercicio llevado a la posición `destino` (desde 0) dentro de su día; los demás días no cambian
const reubicar = (lista, esElItem, destino) => {
  const item = lista.find(esElItem);
  if (!item) return lista;
  const delDia = lista.filter((i) => diaDe(i) === diaDe(item) && i !== item);
  delDia.splice(destino, 0, item);
  let n = 0;
  return lista.map((i) => (diaDe(i) === diaDe(item) ? delDia[n++] : i));
};

// El contenedor que desliza (la ventana): mientras se arrastra cerca de un borde, se lo corre solo
const contenedorConScroll = (elemento) => {
  for (let p = elemento?.parentElement; p; p = p.parentElement) {
    if (/auto|scroll/.test(getComputedStyle(p).overflowY) && p.scrollHeight > p.clientHeight) return p;
  }
  return null;
};
const tarjeta = 'bg-white rounded-xl p-3 sm:p-4 border border-slate-200 shadow-tarjeta';

/**
 * Constructor de rutinas por días, con el cruce preventivo de patologías (RF-09). Ya no es una pantalla fija: se abre
 * en una ventana sobre Rutinas con "+ Nueva rutina", "Editar" o una rutina predeterminada, y la dirección dice qué
 * hay abierto (así "Atrás" la cierra y un link la vuelve a abrir):
 * - Nueva (?nueva=1, con ?socio=ID o eligiendo el socio, y ?plantilla=ID para partir de una rutina predeterminada):
 *   se arma un borrador y se crea todo junto con "Crear rutina".
 * - Edición (?rutina=ID): cada cambio se guarda al momento con PUT / POST / DELETE puntuales.
 * Un socio tiene una sola rutina activa: al crear otra, la anterior pasa a inactiva (se avisa).
 */
const Constructor = ({ onCerrar }) => {
  const navigate = useNavigate();
  const location = useLocation();
  const [params] = useSearchParams();
  const idRutina = params.get('rutina');
  const modoEdicion = Boolean(idRutina);
  const puedeEditar = puedeEditarEntrenamiento(usuarioActual());

  const { socios, cargando: cargandoSocios, error: errorSocios } = useSocios();
  const [catalogo, setCatalogo] = useState({ datos: [], cargando: true, error: '' });
  const [rutina, setRutina] = useState({ datos: null, cargando: modoEdicion, error: '' });

  const [borrador, setBorrador] = useState([]);
  const [nombre, setNombre] = useState('');
  const [objetivo, setObjetivo] = useState('');
  const [cantidadDias, setCantidadDias] = useState(1);
  const [diaActivo, setDiaActivo] = useState(1);

  const [ficha, setFicha] = useState({ estado: 'inicial', patologias: [] });
  // Ejercicios contraindicados para el socio según el backend (regla firme con el diccionario de sinónimos):
  // idEjercicio -> { riesgos (patologías en riesgo), zonas (las etiquetas que se activaron) }. Lo completa el panel
  // EjerciciosAEvitar; null mientras carga.
  const [contraindicados, setContraindicados] = useState(null);
  const [rutinaVigente, setRutinaVigente] = useState(null);
  const [alta, setAlta] = useState({ idEjercicio: '', ...PARAMETROS_INICIALES });
  // El formulario "Agregar ejercicio": el botón del día vacío baja hasta él y pone el cursor en el buscador
  const agregarRef = useRef(null);
  const irAlBuscador = () => {
    agregarRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    agregarRef.current?.querySelector('input[type="search"]')?.focus({ preventScroll: true });
  };
  const [validacion, setValidacion] = useState({ idEjercicio: '', cargando: false, riesgos: [] });
  const [errorAlta, setErrorAlta] = useState('');
  // Confirmación al lado del formulario: en el celular, el aviso de arriba queda fuera de la vista
  const [ultimoAgregado, setUltimoAgregado] = useState(null);
  const [editando, setEditando] = useState(null);
  const [hoverFila, setHoverFila] = useState(null);
  // Ejercicio que se está arrastrando para cambiarlo de lugar en el día: { clave, desde, hasta, paso } (paso: cuánto
  // se corren las demás filas para hacerle lugar). La fila arrastrada sigue al puntero sin pasar por el estado (se
  // mueve en cada píxel); el estado cambia solo cuando cambia el lugar donde caería.
  const [arrastre, setArrastre] = useState(null);
  const gesto = useRef(null);
  const listaRef = useRef(null);
  // Al mover con las flechas del teclado, el foco vuelve al asa del mismo ejercicio (así se puede seguir moviendo)
  const focoPendiente = useRef(null);
  useEffect(() => {
    if (focoPendiente.current === null) return;
    listaRef.current?.querySelector(`[data-asa="${focoPendiente.current}"]`)?.focus();
    focoPendiente.current = null;
  });
  // Si la ventana se cierra en medio de un arrastre, el reloj que la desliza no queda corriendo
  useEffect(() => () => clearInterval(gesto.current?.reloj), []);
  const [ocupado, setOcupado] = useState(false);
  const [creando, setCreando] = useState(false);
  // Solo los datos que faltan para crear la rutina (los demás avisos van a utils/notificar)
  const [aviso, setAviso] = useState(null);
  // Lo último que el constructor puso solo en "Nombre" y "Objetivo" (de la plantilla o del perfil del socio): se
  // reemplaza al elegir otra plantilla u otro socio. Lo que escribió el profesor no se toca.
  const propuesto = useRef({ nombre: '', objetivo: '' });
  // Ejercicios de la última plantilla cargada que el catálogo no tiene (null si no faltó ninguno)
  const [faltantesPlantilla, setFaltantesPlantilla] = useState(null);
  // Rutina predeterminada elegida en Rutinas: se carga sola apenas estén el socio, el catálogo y la ficha médica
  const [plantillaPendiente, setPlantillaPendiente] = useState(() => (modoEdicion ? null : plantillaPorId(params.get('plantilla'))));

  // Cambia lo que muestra la ventana sin sumar pasos al "Atrás" del navegador (que la cierra y vuelve a la lista).
  // desdeLista: la ventana se abrió desde Rutinas (al cerrarla se vuelve un paso atrás en lugar de sumar otro)
  const irA = (busqueda, extra = {}) => navigate({ pathname: location.pathname, search: `?${new URLSearchParams(busqueda)}` },
    { replace: true, state: { desdeLista: location.state?.desdeLista, ...extra } });


  const idSocio = modoEdicion ? (rutina.datos ? String(rutina.datos.idSocio) : null) : params.get('socio');
  const socio = useMemo(() => {
    if (!idSocio) return null;
    const encontrado = socios.find((s) => String(s.idSocio) === idSocio);
    if (encontrado) return encontrado;
    return rutina.datos ? { idSocio: rutina.datos.idSocio, nombreCompleto: rutina.datos.nombreSocio, estado: 'ACTIVO' } : null;
  }, [idSocio, socios, rutina.datos]);

  // ---- Carga de datos ----

  useEffect(() => {
    if (!puedeEditar) return;
    cargarCatalogo()
      .then((datos) => setCatalogo({ datos, cargando: false, error: '' }))
      .catch((e) => setCatalogo({ datos: [], cargando: false, error: e.message }));
  }, [puedeEditar]);

  const recargarRutina = useCallback(async () => {
    try {
      const datos = await obtenerJson(`/rutinas/${idRutina}`, 'No se pudo cargar la rutina.');
      setRutina({ datos, cargando: false, error: '' });
      return datos;
    } catch (e) {
      setRutina((r) => ({ ...r, cargando: false, error: e.message }));
      return null;
    }
  }, [idRutina]);

  const cargarInicial = useCallback(async () => {
    setRutina((r) => ({ ...r, cargando: true, error: '' }));
    const datos = await recargarRutina();
    if (!datos) return;
    setNombre(datos.nombre);
    setObjetivo(datos.objetivo || '');
    setCantidadDias(Math.max(1, datos.totalDias));
  }, [recargarRutina]);

  useEffect(() => { if (modoEdicion) cargarInicial(); }, [modoEdicion, cargarInicial]);

  // Ficha médica (patologías del certificado vigente)
  useEffect(() => {
    if (!idSocio || !puedeEditar) { setFicha({ estado: 'inicial', patologias: [] }); return undefined; }
    let vigente = true;
    setFicha({ estado: 'cargando', patologias: [] });
    cargarPatologias(idSocio).then((f) => { if (vigente) setFicha(f); });
    return () => { vigente = false; };
  }, [idSocio, puedeEditar]);

  // Completa un campo si está vacío o si lo que tiene lo había puesto el propio constructor
  const proponer = (campo, actual, setter, valor) => {
    if (actual.trim() !== '' && actual !== propuesto.current[campo]) return;
    propuesto.current[campo] = valor;
    setter(valor);
  };

  // El objetivo que el socio eligió en su ficha: en una rutina nueva va de entrada en "Objetivo", y le gana al de una
  // rutina predeterminada (la plantilla es genérica; el objetivo es del socio)
  const objetivoSocio = socio?.objetivo?.trim() || '';
  useEffect(() => {
    if (modoEdicion || !socio) return;
    proponer('objetivo', objetivo, setObjetivo, objetivoSocio);
  }, [modoEdicion, socio?.idSocio, objetivoSocio]); // eslint-disable-line react-hooks/exhaustive-deps

  // Rutina activa que la nueva va a reemplazar
  useEffect(() => {
    if (modoEdicion || !idSocio) { setRutinaVigente(null); return undefined; }
    let vigente = true;
    obtenerJson(`/rutinas/socio/${idSocio}`)
      .then((lista) => { if (vigente) setRutinaVigente(lista[0] || null); })
      .catch(() => { if (vigente) setRutinaVigente(null); });
    return () => { vigente = false; };
  }, [modoEdicion, idSocio]);

  // Antes del efecto que lo usa: una const declarada más abajo todavía no existe cuando se arma la lista de dependencias
  const catalogoPorId = useMemo(() => new Map(catalogo.datos.map((e) => [e.idEjercicio, e])), [catalogo.datos]);

  // Cruce preventivo del ejercicio elegido (lo resuelve el backend con la ficha médica)
  useEffect(() => {
    if (!alta.idEjercicio || !idSocio || !puedeEditar) { setValidacion({ idEjercicio: '', cargando: false, riesgos: [] }); return undefined; }
    let vigente = true;
    if (Number(alta.idEjercicio) < 0) {
      setValidacion({ idEjercicio: alta.idEjercicio, cargando: false, riesgos: riesgosLocales(ficha.patologias, catalogoPorId.get(Number(alta.idEjercicio))?.patologiasContraindicadas) });
      return undefined;
    }
    setValidacion({ idEjercicio: alta.idEjercicio, cargando: true, riesgos: [] });
    obtenerJson(`/rutinas/validar-ejercicio?idSocio=${idSocio}&idEjercicio=${alta.idEjercicio}`)
      .then((r) => { if (vigente) setValidacion({ idEjercicio: alta.idEjercicio, cargando: false, riesgos: r.riesgos || [] }); })
      .catch(() => { if (vigente) setValidacion({ idEjercicio: alta.idEjercicio, cargando: false, riesgos: [] }); });
    return () => { vigente = false; };
  }, [alta.idEjercicio, idSocio, puedeEditar, ficha.patologias, catalogoPorId]);

  // ---- Derivados ----

  const items = modoEdicion
    ? (rutina.datos?.ejercicios || []).map((e) => ({ ...e, clave: e.idRutinaEjercicio }))
    : borrador;
  const soloLectura = modoEdicion && rutina.datos && !rutina.datos.activa;
  // Cualquier profesor puede editar la rutina de cualquier socio, pero tiene que saber de quién es antes de cambiarla
  const deOtroProfesor = modoEdicion && !soloLectura && rutina.datos?.nombreProfesor
    && rutina.datos.idProfesor !== usuarioActual()?.idUsuario;
  const totalDias = Math.min(DIAS_MAXIMOS, Math.max(cantidadDias, mayorDia(items), 1));
  const dia = Math.min(diaActivo, totalDias);
  const delDia = items.filter((i) => diaDe(i) === dia);
  const diasVacios = Array.from({ length: totalDias }, (_, i) => i + 1).filter((d) => !items.some((i) => diaDe(i) === d));
  // Patologías del socio que chocan con el ejercicio: las que calculó el backend (entiende sinónimos, como
  // "rotuliana" = rodilla) o, mientras carga o para un ejercicio que todavía no está en la base, el cálculo local.
  const riesgosDe = (idEjercicio) => (contraindicados && idEjercicio > 0
    ? contraindicados.get(idEjercicio)?.riesgos || []
    : riesgosLocales(ficha.patologias, catalogoPorId.get(idEjercicio)?.patologiasContraindicadas));
  // El motivo en pocas palabras, para las marcas: la zona que se activó ("Lumbar") o, si todavía no se sabe (mientras
  // carga), la patología. El texto completo del certificado queda en el detalle de la ficha médica.
  const motivoDe = (idEjercicio, riesgos) => {
    const zonas = contraindicados?.get(Number(idEjercicio))?.zonas || [];
    return zonas.length > 0 ? zonas.map(nombreZona).join(', ') : riesgos.map(comoOracion).join(', ');
  };
  const detalleDe = (riesgos) => `Contraindicado por: ${riesgos.map(comoOracion).join(', ')}`;
  // Marca ⚠ de cada ejercicio contraindicado en el buscador (bloquea y pide confirmación al agregarlo)
  const marcaDe = (e) => {
    const riesgos = riesgosDe(e.idEjercicio);
    return riesgos.length > 0 ? { tipo: 'riesgo', texto: motivoDe(e.idEjercicio, riesgos), titulo: detalleDe(riesgos) } : null;
  };
  // Ejercicios del borrador contraindicados que nadie confirmó (llegan así desde una rutina predeterminada)
  const sinConfirmar = borrador.filter((i) => !i.forzar && riesgosDe(i.idEjercicio).length > 0).length;
  // El profesor decide indicar igual un ejercicio contraindicado del borrador: se agrega con forzar y el backend
  // registra quién, cuándo y por qué patologías
  const confirmarRiesgo = async (item) => {
    const riesgos = riesgosDe(item.idEjercicio);
    if (!await confirmar(`¿Indicar "${item.nombreEjercicio}" igual?\n\nEstá contraindicado por: `
      + `${riesgos.map(comoOracion).join(', ')}. Queda registrado que lo decidiste vos.`,
      { confirmar: 'Indicarlo igual', peligro: true })) return;
    setBorrador((b) => b.map((i) => (i.clave === item.clave ? { ...i, forzar: true, riesgos } : i)));
  };
  const riesgosAlta = validacion.idEjercicio === alta.idEjercicio ? validacion.riesgos : [];
  const validando = Boolean(alta.idEjercicio) && (validacion.cargando || validacion.idEjercicio !== alta.idEjercicio);
  const datosCambiaron = modoEdicion && rutina.datos
    && (nombre.trim() !== rutina.datos.nombre || (objetivo.trim() || null) !== (rutina.datos.objetivo || null));
  const socioInactivo = !modoEdicion && socio && socio.estado && socio.estado !== 'ACTIVO';
  // PDF de la rutina guardada: se vuelve a armar cada vez que cambia (cada cambio la relee del backend)
  const documentoPdf = useMemo(
    () => (rutina.datos ? documentoRutina(rutina.datos, { objetivoSocio: socio?.objetivo }) : null),
    [rutina.datos, socio?.objetivo],
  );

  // ---- Acciones ----

  // Ejecuta cambios sobre la rutina guardada y la vuelve a leer (el backend reordena días y posiciones)
  const ejecutar = async (operacion, textoExito) => {
    setOcupado(true);
    setAviso(null);
    const error = await operacion();
    await recargarRutina();
    setOcupado(false);
    if (error) notificar.error(error);
    else notificar.exito(textoExito);
    return !error;
  };

  const errorDe = (r, porDefecto) => (r.ok ? '' : (r.data?.error || porDefecto));

  const elegirSocio = async (s) => {
    if (s === null && borrador.length > 0
      && !await confirmar('Si cambiás de socio se descartan los ejercicios que agregaste (los riesgos dependen de la ficha de cada socio). ¿Continuar?', { confirmar: 'Cambiar de socio', cancelar: 'Volver' })) {
      return;
    }
    setBorrador([]);
    setCantidadDias(1);
    setDiaActivo(1);
    setAviso(null);
    setErrorAlta('');
    setUltimoAgregado(null);
    setFaltantesPlantilla(null);
    // El nombre y el objetivo que venían de la plantilla o del socio anterior se van con el borrador
    if (nombre === propuesto.current.nombre) setNombre('');
    if (objetivo === propuesto.current.objetivo) setObjetivo('');
    propuesto.current = { nombre: '', objetivo: '' };
    irA({ nueva: '1', ...(s ? { socio: String(s.idSocio) } : {}) });
  };

  const cambiarAlta = (campo, valor) => {
    setErrorAlta('');
    if (campo === 'idEjercicio') setUltimoAgregado(null);
    setAlta((a) => ({ ...a, [campo]: valor }));
  };

  // Después de agregar: series, repeticiones y descanso quedan para el próximo (suelen repetirse); carga y notas no
  const limpiarAlta = () => setAlta((a) => ({ ...a, idEjercicio: '', pesoSugeridoKg: '', observaciones: '' }));

  const agregar = async (forzar) => {
    setErrorAlta('');
    const ejercicio = catalogoPorId.get(Number(alta.idEjercicio));
    if (!ejercicio) { setErrorAlta('Elegí un ejercicio del catálogo.'); return; }
    const { datos, error } = validarParametros(alta);
    if (error) { setErrorAlta(error); return; }
    if (riesgosAlta.length > 0 && !forzar) return; // se confirma con "Agregar igual"

    const agregado = { nombre: ejercicio.nombre, detalle: `${seriesPorReps(datos.series, datos.repeticiones)} · ${formatKg(datos.pesoSugeridoKg)}`, dia };
    if (!modoEdicion) {
      setBorrador((b) => [...b, {
        clave: nuevaClave(), idEjercicio: ejercicio.idEjercicio, nombreEjercicio: ejercicio.nombre,
        grupoMuscular: ejercicio.grupoMuscular, urlMedia: ejercicio.urlMedia, diaNumero: dia, ...datos, forzar, riesgos: riesgosAlta,
      }]);
      limpiarAlta();
      setUltimoAgregado(agregado);
      return;
    }

    setOcupado(true);
    const r = await enviarJson(`/rutinas/${idRutina}/ejercicios?forzar=${forzar}`, 'POST',
      { idEjercicio: ejercicio.idEjercicio, diaNumero: dia, ...datos });
    if (!r.ok) {
      setOcupado(false);
      if (r.data?.riesgos?.length) setValidacion({ idEjercicio: alta.idEjercicio, cargando: false, riesgos: r.data.riesgos });
      setErrorAlta(r.data?.error || 'No se pudo agregar el ejercicio.');
      return;
    }
    limpiarAlta();
    await recargarRutina();
    setOcupado(false);
    setUltimoAgregado(agregado);
    notificar.exito(`${ejercicio.nombre} agregado al Día ${dia}${forzar ? ' (riesgo asumido)' : ''}.`);
  };

  // Lleva un ejercicio a otra posición (desde 0) dentro de su día: arrastrándolo o con las flechas del teclado
  const moverA = async (item, destino) => {
    const indice = delDia.findIndex((i) => i.clave === item.clave);
    if (indice < 0 || destino === indice || destino < 0 || destino >= delDia.length) return;
    if (!modoEdicion) {
      setBorrador((b) => reubicar(b, (i) => i.clave === item.clave, destino));
      return;
    }
    // Queda en su lugar nuevo al soltarlo, sin esperar al backend (si falla, la relectura lo devuelve a donde estaba)
    setRutina((r) => (r.datos ? {
      ...r, datos: { ...r.datos, ejercicios: reubicar(r.datos.ejercicios, (i) => i.idRutinaEjercicio === item.idRutinaEjercicio, destino) },
    } : r));
    await ejecutar(async () => errorDe(
      await enviarJson(`/rutinas/${idRutina}/ejercicios/${item.idRutinaEjercicio}`, 'PUT', { orden: destino + 1 }),
      'No se pudo mover el ejercicio.',
    ));
  };

  // ---- Arrastrar un ejercicio para cambiarlo de lugar (mouse, dedo o lápiz: eventos de puntero) ----

  // Dónde caería la fila arrastrada: pasa al lugar de otra cuando su borde cruza la mitad de esa otra
  const actualizarArrastre = () => {
    const g = gesto.current;
    if (!g) return;
    const corrido = (g.contenedor?.scrollTop ?? 0) - g.scroll0; // lo que deslizó la ventana desde que empezó
    const dy = Math.max(g.minimo, Math.min(g.maximo, g.y - g.y0 + corrido));
    g.fila.style.transform = `translateY(${dy}px)`;
    let hasta = g.desde;
    g.cajas.forEach((c, i) => {
      const mitad = c.top + c.height / 2;
      if (i < g.desde && g.cajas[g.desde].top + dy < mitad) hasta -= 1;
      if (i > g.desde && g.cajas[g.desde].bottom + dy > mitad) hasta += 1;
    });
    if (hasta !== g.hasta) {
      g.hasta = hasta;
      setArrastre((a) => (a ? { ...a, hasta } : a));
    }
  };

  // Cerca del borde de arriba o de abajo de la ventana, la desliza sola mientras se sostiene el ejercicio (corre
  // con un reloj durante el arrastre: el puntero quieto en el borde no genera eventos)
  const deslizarVentana = () => {
    const g = gesto.current;
    if (!g?.contenedor) return;
    const caja = g.contenedor.getBoundingClientRect();
    const velocidad = g.y < caja.top + 56 ? -10 : g.y > caja.bottom - 56 ? 10 : 0;
    if (!velocidad) return;
    const antes = g.contenedor.scrollTop;
    g.contenedor.scrollTop += velocidad;
    if (g.contenedor.scrollTop !== antes) actualizarArrastre();
  };

  const empezarArrastre = (e, item, indice) => {
    if (ocupado || delDia.length < 2 || (e.pointerType === 'mouse' && e.button !== 0)) return;
    const filas = [...listaRef.current.children];
    const cajas = filas.map((f) => f.getBoundingClientRect());
    const contenedor = contenedorConScroll(listaRef.current);
    // Las demás se corren el alto de la fila arrastrada más la separación entre filas
    const paso = cajas[indice].height + (cajas[1].top - cajas[0].bottom);
    gesto.current = {
      item, fila: filas[indice], cajas, contenedor, desde: indice, hasta: indice, reloj: setInterval(deslizarVentana, 16),
      y0: e.clientY, y: e.clientY, scroll0: contenedor?.scrollTop ?? 0,
      minimo: cajas[0].top - cajas[indice].top, maximo: cajas[cajas.length - 1].bottom - cajas[indice].bottom,
    };
    // Con el puntero capturado, el asa sigue recibiendo el movimiento aunque el puntero se salga de ella
    try { e.currentTarget.setPointerCapture(e.pointerId); } catch { /* sin captura, sigue mientras esté sobre el asa */ }
    setHoverFila(null);
    setArrastre({ clave: item.clave, desde: indice, hasta: indice, paso });
  };

  const seguirArrastre = (e) => {
    const g = gesto.current;
    if (!g) return;
    g.y = e.clientY;
    actualizarArrastre();
  };

  // soltar: lo deja en el lugar nuevo. Sin soltar (se interrumpió el gesto): vuelve a donde estaba.
  const terminarArrastre = (soltar) => {
    const g = gesto.current;
    if (!g) return;
    gesto.current = null;
    clearInterval(g.reloj);
    g.fila.style.transform = '';
    setArrastre(null);
    if (soltar && g.hasta !== g.desde) moverA(g.item, g.hasta);
  };

  const teclaEnAsa = (e, item, indice) => {
    const delta = e.key === 'ArrowUp' ? -1 : e.key === 'ArrowDown' ? 1 : 0;
    if (!delta) return;
    e.preventDefault();
    if (ocupado || gesto.current) return;
    focoPendiente.current = item.clave;
    moverA(item, indice + delta);
  };

  const quitar = async (item) => {
    if (!modoEdicion) { setBorrador((b) => b.filter((i) => i.clave !== item.clave)); return; }
    if (!await confirmar(`¿Quitar "${item.nombreEjercicio}" de la rutina?`, { confirmar: 'Quitar ejercicio' })) return;
    await ejecutar(async () => errorDe(
      await enviarJson(`/rutinas/${idRutina}/ejercicios/${item.idRutinaEjercicio}`, 'DELETE'),
      'No se pudo quitar el ejercicio.',
    ), `${item.nombreEjercicio} quitado de la rutina.`);
  };

  const agregarDia = () => {
    if (totalDias >= DIAS_MAXIMOS) return;
    setCantidadDias(totalDias + 1);
    setDiaActivo(totalDias + 1);
  };

  const quitarDia = async () => {
    if (totalDias <= 1) return;
    const d = dia;
    const delDiaQuitado = items.filter((i) => diaDe(i) === d);
    const posteriores = items.filter((i) => diaDe(i) > d); // ya vienen por día y orden
    if (delDiaQuitado.length > 0 || posteriores.length > 0) {
      const texto = delDiaQuitado.length > 0
        ? `¿Quitar el Día ${d} y sus ${delDiaQuitado.length} ${delDiaQuitado.length === 1 ? 'ejercicio' : 'ejercicios'}?`
        : `¿Quitar el Día ${d}?`;
      if (!await confirmar(`${texto}${posteriores.length > 0 ? '\n\nLos días siguientes se corren un lugar.' : ''}`,
        { confirmar: 'Quitar día' })) return;
    }
    const nuevoTotal = totalDias - 1;
    if (modoEdicion) {
      await ejecutar(async () => {
        for (const i of delDiaQuitado) {
          const error = errorDe(await enviarJson(`/rutinas/${idRutina}/ejercicios/${i.idRutinaEjercicio}`, 'DELETE'), 'No se pudo quitar un ejercicio del día.');
          if (error) return error;
        }
        for (const i of posteriores) {
          const error = errorDe(await enviarJson(`/rutinas/${idRutina}/ejercicios/${i.idRutinaEjercicio}`, 'PUT', { diaNumero: diaDe(i) - 1 }),
            'No se pudo correr un ejercicio de día.');
          if (error) return error;
        }
        return '';
      }, `Día ${d} quitado.`);
    } else {
      setBorrador((b) => b.filter((i) => diaDe(i) !== d).map((i) => (diaDe(i) > d ? { ...i, diaNumero: diaDe(i) - 1 } : i)));
    }
    setCantidadDias(nuevoTotal);
    setDiaActivo(Math.min(d, nuevoTotal));
  };

  const abrirEdicion = (item) => setEditando({ item, valores: { ...parametrosDe(item), diaNumero: String(diaDe(item)) }, error: '', guardando: false });

  const guardarEdicion = async () => {
    const { item, valores } = editando;
    const { datos, error } = validarParametros(valores);
    if (error) { setEditando((e) => ({ ...e, error })); return; }
    const nuevoDia = Number(valores.diaNumero);

    if (!modoEdicion) {
      setBorrador((b) => {
        const actualizado = { ...item, ...datos, diaNumero: nuevoDia };
        if (nuevoDia === diaDe(item)) return b.map((i) => (i.clave === item.clave ? actualizado : i));
        return [...b.filter((i) => i.clave !== item.clave), actualizado]; // al final del otro día
      });
      if (nuevoDia > totalDias) setCantidadDias(nuevoDia);
      setEditando(null);
      return;
    }

    const cambios = {};
    for (const campo of CAMPOS_PARAMETROS) {
      if ((datos[campo] ?? null) !== (item[campo] ?? null)) cambios[campo] = datos[campo];
    }
    if (nuevoDia !== diaDe(item)) cambios.diaNumero = nuevoDia;
    if (Object.keys(cambios).length === 0) { setEditando(null); return; }
    setEditando((e) => ({ ...e, guardando: true, error: '' }));
    const r = await enviarJson(`/rutinas/${idRutina}/ejercicios/${item.idRutinaEjercicio}`, 'PUT', cambios);
    if (!r.ok) { setEditando((e) => ({ ...e, guardando: false, error: r.data?.error || 'No se pudieron guardar los cambios.' })); return; }
    setEditando(null);
    if (nuevoDia > totalDias) setCantidadDias(nuevoDia);
    await recargarRutina();
    notificar.exito(`${item.nombreEjercicio} actualizado${cambios.diaNumero ? ` y movido al Día ${nuevoDia}` : ''}.`);
  };

  const guardarDatos = async () => {
    if (!nombre.trim()) { setAviso({ tipo: 'error', texto: 'Indicá el nombre de la rutina.' }); return; }
    const cambios = {};
    if (nombre.trim() !== rutina.datos.nombre) cambios.nombre = nombre.trim();
    if ((objetivo.trim() || null) !== (rutina.datos.objetivo || null)) cambios.objetivo = objetivo.trim() || null;
    const ok = await ejecutar(async () => errorDe(await enviarJson(`/rutinas/${idRutina}`, 'PUT', cambios),
      'No se pudieron guardar el nombre y el objetivo.'), 'Nombre y objetivo guardados.');
    if (ok) { setNombre(nombre.trim()); setObjetivo(objetivo.trim()); }
  };

  const crear = async () => {
    setAviso(null);
    if (!socio) { setAviso({ tipo: 'error', texto: 'Elegí el socio.' }); return; }
    if (!nombre.trim()) { setAviso({ tipo: 'error', texto: 'Indicá el nombre de la rutina.' }); return; }
    if (borrador.length === 0) { setAviso({ tipo: 'error', texto: 'Agregá al menos un ejercicio.' }); return; }
    if (rutinaVigente && !await confirmar(`${socio.nombreCompleto} ya tiene la rutina activa "${rutinaVigente.nombre}"`
      + `${rutinaVigente.nombreProfesor ? `, armada por ${rutinaVigente.nombreProfesor}` : ''}.\n\n`
      + 'Al crear esta, aquella pasa a inactiva (queda guardada). ¿Crear la nueva rutina?', { confirmar: 'Crear rutina nueva' })) return;

    setCreando(true);
    const r = await enviarJson('/rutinas', 'POST', { idSocio: socio.idSocio, nombre: nombre.trim(), objetivo: objetivo.trim() || null });
    if (!r.ok) {
      setCreando(false);
      notificar.error(r.data?.error || 'No se pudo crear la rutina.');
      return;
    }
    const idNueva = r.data.idRutina;
    const rechazados = [];
    const ordenados = [...borrador].sort((a, b) => diaDe(a) - diaDe(b)); // sort estable: respeta el orden dentro del día
    for (const item of ordenados) {
      const { clave, nombreEjercicio, grupoMuscular, urlMedia, forzar, riesgos, ...datos } = item;
      const resp = await enviarJson(`/rutinas/${idNueva}/ejercicios?forzar=${Boolean(forzar)}`, 'POST', datos);
      if (!resp.ok) rechazados.push(`${nombreEjercicio}: ${resp.data?.error || 'error desconocido'}`);
    }
    setCreando(false);
    const reemplazo = rutinaVigente ? ` "${rutinaVigente.nombre}" quedó inactiva.` : '';
    if (rechazados.length > 0) {
      notificar.error(`Rutina creada, pero no se pudieron agregar: ${rechazados.join(' | ')}.${reemplazo}`);
    } else {
      notificar.exito(`Rutina "${nombre.trim()}" creada para ${socio.nombreCompleto} con ${ordenados.length} ejercicios.${reemplazo} Ya podés imprimirla o mandársela en PDF, y seguir ajustándola desde acá: los cambios se guardan al momento.`);
    }
    irA({ rutina: String(idNueva) });
  };

  // Rutina predeterminada -> borrador (reemplaza lo que había, preguntando). El nombre pasa a ser el de la plantilla y
  // el objetivo, el del socio o, si no eligió ninguno, el de la plantilla; salvo que el profesor haya escrito otra cosa.
  // Los contraindicados para este socio quedan marcados con ⚠: al crear no se agregan sin confirmar.
  const cargarPlantilla = async (plantilla) => {
    if (!plantilla) return;
    if (borrador.length > 0
      && !await confirmar(`¿Reemplazar los ${borrador.length} ejercicios del borrador por la rutina "${plantilla.nombre}"?`, { confirmar: 'Reemplazar ejercicios' })) return;
    const { items: nuevos, faltantes } = armarDesdePlantilla(plantilla, catalogo.datos);
    setBorrador(nuevos.map((i) => ({ ...i, clave: nuevaClave(), forzar: false, riesgos: [] })));
    setCantidadDias(Math.min(DIAS_MAXIMOS, plantilla.dias.length));
    setDiaActivo(1);
    proponer('nombre', nombre, setNombre, plantilla.nombre);
    proponer('objetivo', objetivo, setObjetivo, objetivoSocio || plantilla.objetivo);
    setUltimoAgregado(null);
    setErrorAlta('');
    setFaltantesPlantilla(faltantes.length ? faltantes : null);
    // Un aviso corto que se va solo: lo que hay que revisar (los ⚠ y lo que faltó) queda escrito arriba del borrador
    notificar.exito(`"${plantilla.nombre}" cargada: ${nuevos.length} ejercicios en ${plantilla.dias.length} días.`);
  };

  const fichaLista = ficha.estado !== 'inicial' && ficha.estado !== 'cargando';
  useEffect(() => {
    if (!plantillaPendiente || !socio || catalogo.cargando || !fichaLista) return;
    setPlantillaPendiente(null);
    cargarPlantilla(plantillaPendiente);
  }, [plantillaPendiente, socio, catalogo.cargando, fichaLista]); // eslint-disable-line react-hooks/exhaustive-deps

  // Cerrar la ventana: con un borrador sin crear se pregunta (se perdería); en la edición ya está todo guardado
  const cerrar = async () => {
    if (creando || ocupado) return;
    if (!modoEdicion && borrador.length > 0
      && !await confirmar('La rutina todavía no se creó: si cerrás, se pierden los ejercicios que agregaste. ¿Cerrar igual?', { confirmar: 'Cerrar sin guardar', cancelar: 'Seguir editando' })) return;
    onCerrar();
  };

  // ---- Vista ----

  // La rutina guardada se imprime o se le manda al socio en PDF (en el celular, por WhatsApp con Compartir)
  const barraPdf = documentoPdf && (
    <div className="bg-slate-50 border border-slate-200 rounded-xl px-3 py-2 flex flex-col lg:flex-row lg:items-center gap-2">
      <div className="flex items-center gap-2 lg:flex-1 min-w-0">
        <FileText className="w-4 h-4 text-acento-600 shrink-0" />
        <p className="text-xs text-slate-600"><b className="text-slate-800">Rutina en PDF</b> para imprimir o mandarle al socio</p>
      </div>
      <BotonesPdf documento={documentoPdf} className="lg:shrink-0" />
    </div>
  );

  // Ventana grande (alto fijo: no salta mientras carga) con la lista de Rutinas detrás
  const ventana = (contenido) => (
    <Modal ancho="max-w-6xl" alto="h-[92dvh]" onClose={cerrar}
      titulo={modoEdicion ? `Editar rutina${rutina.datos ? `: ${rutina.datos.nombre}` : ''}` : 'Nueva rutina'}
      subtitulo={modoEdicion
        ? 'Cada cambio se guarda al momento: agregá, arrastrá o quitá ejercicios de cada día.'
        : 'Armá la rutina por días o partí de una rutina predeterminada. El cruce con la ficha médica avisa si un ejercicio está contraindicado.'}>
      <div className="space-y-3">{contenido}</div>
    </Modal>
  );

  if (!puedeEditar) {
    return ventana(
      <>
        {barraPdf}
        <Aviso tipo="info">Las rutinas las arman y modifican los profesores y los administradores. Desde tu usuario podés consultarlas.</Aviso>
        {modoEdicion && (rutina.cargando ? <Cargando texto="Cargando rutina..." />
          : rutina.error ? <ErrorCaja mensaje={rutina.error} />
            : rutina.datos && (
              <div className={tarjeta}>
                <h2 className="text-base font-bold text-slate-800">{rutina.datos.nombre}</h2>
                <p className="text-sm text-slate-500 mb-3">{rutina.datos.nombreSocio} · {rutina.datos.objetivo || 'Sin objetivo'}</p>
                <DetalleRutina rutina={rutina.datos} />
              </div>
            ))}
      </>,
    );
  }

  // Una fila por ejercicio, en un renglón: asa para arrastrar, número, miniatura, nombre, series y carga, y los botones.
  // Las notas y el riesgo asumido suman un renglón solo cuando existen.
  const filaEjercicio = (item, indice) => {
    const riesgos = item.riesgos?.length ? item.riesgos : riesgosDe(item.idEjercicio);
    // Riesgo asumido: el profesor lo confirmó (en el borrador) o ya quedó registrado en la rutina guardada
    const asumido = Boolean(item.forzar || textoForzado(item));
    const descanso = formatDescanso(item.descansoSegundos);
    const ejercicioVisual = {
      idEjercicio: item.idEjercicio,
      nombre: item.nombreEjercicio,
      grupoMuscular: item.grupoMuscular,
      urlMedia: item.urlMedia || catalogoPorId.get(item.idEjercicio)?.urlMedia,
    };
    const actualizarHoverFila = (e) => {
      if (gesto.current) return; // mientras se arrastra no se abre la vista previa
      const { x, y } = calcularPosicionHover(e.clientX, e.clientY);
      setHoverFila({ ejercicio: ejercicioVisual, x, y });
    };
    const arrastrada = arrastre?.clave === item.clave;
    // Las filas entre el lugar de origen y donde caería la arrastrada se corren para hacerle lugar
    let corrimiento = 0;
    if (arrastre && !arrastrada) {
      if (indice > arrastre.desde && indice <= arrastre.hasta) corrimiento = -arrastre.paso;
      else if (indice < arrastre.desde && indice >= arrastre.hasta) corrimiento = arrastre.paso;
    }
    // Mientras se arrastra, cada fila ya muestra el número que le quedaría
    const numero = arrastrada ? arrastre.hasta + 1 : indice + 1 + Math.sign(corrimiento);
    const sePuedeMover = !soloLectura && delDia.length > 1;
    // Series, carga y descanso: a la derecha del nombre; en el celular, en su propio renglón (al lado no entran)
    const parametros = (
      <>
        <b className="text-slate-800">{seriesPorReps(item.series, item.repeticiones)}</b> · {formatKg(item.pesoSugeridoKg)}
        {descanso && (
          <span title="Descanso entre series"> · <Timer className="inline w-3.5 h-3.5 -mt-0.5 text-slate-400" aria-hidden="true" />
            <span className="sr-only">descanso</span> {descanso}
          </span>
        )}
      </>
    );
    return (
      <li
        key={item.clave}
        onMouseEnter={actualizarHoverFila}
        onMouseMove={actualizarHoverFila}
        onMouseLeave={() => setHoverFila(null)}
        style={arrastre && !arrastrada ? { transform: `translateY(${corrimiento}px)` } : undefined}
        className={`px-2 py-1 rounded-lg border ${!riesgos.length ? 'bg-white border-slate-200'
          : asumido ? 'bg-amber-50 border-amber-200' : 'bg-rose-50 border-rose-300'} ${
          arrastrada ? 'relative z-10 shadow-lg ring-2 ring-acento-300' : arrastre ? 'transition-transform duration-150' : ''}`}
      >
        <div className="flex items-center gap-2">
          {sePuedeMover && (
            <button type="button" data-asa={item.clave} className={asaArrastre} title="Arrastrá para cambiarlo de lugar"
              aria-label={`Mover ${item.nombreEjercicio}: arrastrá o usá las flechas arriba y abajo`}
              onPointerDown={(e) => empezarArrastre(e, item, indice)} onPointerMove={seguirArrastre}
              onPointerUp={() => terminarArrastre(true)} onPointerCancel={() => terminarArrastre(false)}
              onLostPointerCapture={() => terminarArrastre(false)} onKeyDown={(e) => teclaEnAsa(e, item, indice)}>
              <GripVertical className="w-4 h-4" />
            </button>
          )}
          <span className="w-4 text-center text-xs font-bold text-slate-500 tabular-nums shrink-0">{numero}</span>
          <span className="hidden sm:block shrink-0"><MiniaturaGif ejercicio={ejercicioVisual} tamano="w-8 h-8" /></span>
          <div className="flex-1 min-w-0 flex items-center gap-3">
            <div className="flex-1 min-w-0 flex flex-wrap items-center gap-x-2">
              <p className="text-sm font-semibold text-slate-800 leading-snug">{item.nombreEjercicio}</p>
              <span className="text-xs text-slate-500">{nombreGrupo(item.grupoMuscular)}</span>
            </div>
            <p className="hidden sm:block text-sm text-slate-600 shrink-0 text-right whitespace-nowrap">{parametros}</p>
          </div>
          {!soloLectura && (
            <div className="flex gap-1 shrink-0">
              <button onClick={() => abrirEdicion(item)} disabled={ocupado} className={botonIcono} aria-label={`Editar ${item.nombreEjercicio}`} title="Editar o pasar a otro día">
                <Pencil className="w-4 h-4" />
              </button>
              <button onClick={() => quitar(item)} disabled={ocupado} className={`${botonIcono} hover:text-rose-700! hover:bg-rose-50!`} aria-label={`Quitar ${item.nombreEjercicio}`} title="Quitar">
                <Trash2 className="w-4 h-4" />
              </button>
            </div>
          )}
        </div>
        <p className="sm:hidden pl-1 pb-0.5 text-sm text-slate-600">{parametros}</p>
        {/* RF-09: la contraindicación escrita entera (no solo al pasar el mouse, que en la tablet no existe). Rojo
            mientras nadie la confirmó; ámbar cuando el profesor asumió el riesgo */}
        {riesgos.length > 0 && !textoForzado(item) && (
          <div className={`my-1 sm:ml-6 flex flex-wrap items-center gap-x-2 gap-y-1 rounded-md border px-2 py-1 text-sm ${
            asumido ? 'bg-amber-50 border-amber-300 text-amber-900' : 'bg-rose-50 border-rose-300 text-rose-800'}`}>
            <AlertTriangle className="w-4 h-4 shrink-0" aria-hidden="true" />
            <span className="flex-1 min-w-0"><b>{asumido ? 'Riesgo asumido' : 'Contraindicado'}:</b> {riesgos.map(comoOracion).join(', ')}</span>
            {!asumido && !modoEdicion && !soloLectura && (
              <button type="button" onClick={() => confirmarRiesgo(item)}
                className="px-2 py-0.5 tactil:min-h-11 rounded-md border border-rose-300 bg-white text-rose-800 text-xs font-semibold hover:bg-rose-100">
                Indicarlo igual
              </button>
            )}
          </div>
        )}
        {(item.observaciones || textoForzado(item)) && (
          <div className="pl-1 sm:pl-6 pb-0.5 text-xs">
            {item.observaciones && <p className="text-slate-500 italic">{item.observaciones}</p>}
            {textoForzado(item) && <p className="text-amber-800 font-medium">⚠ {textoForzado(item)}</p>}
          </div>
        )}
      </li>
    );
  };

  const opcionesDia = Array.from({ length: Math.min(DIAS_MAXIMOS, totalDias + 1) }, (_, i) => i + 1);

  return ventana(
    <>
      {barraPdf}
      {aviso && <Aviso tipo={aviso.tipo} onCerrar={() => setAviso(null)}>{aviso.texto}</Aviso>}

      {modoEdicion && !rutina.datos ? (
        rutina.cargando ? <Cargando texto="Cargando rutina..." />
          : <ErrorCaja mensaje={rutina.error || 'No se encontró la rutina.'} onReintentar={cargarInicial} />
      ) : (
        // Dos columnas recién desde 1280 px: con el menú lateral, una tablet acostada deja unos 720 px y la rutina
        // quedaría angosta. Hasta ahí, socio y ficha van arriba, de a dos tarjetas cuando entran.
        <div className="flex flex-col xl:flex-row gap-3 sm:gap-4 items-start">
          {/* Socio, ficha médica y rutina vigente */}
          <aside className="w-full xl:w-80 2xl:w-96 shrink-0 grid gap-3 items-start grid-cols-[repeat(auto-fit,minmax(min(100%,18rem),1fr))] xl:grid-cols-1">
            <div className={tarjeta}>
              <h2 className="text-base font-bold text-slate-800 mb-2 flex items-center gap-2"><User className="w-5 h-5 text-acento-600" /> Socio</h2>
              {!modoEdicion && idSocio && !socio && cargandoSocios ? <Cargando texto="Cargando socio..." /> : (
                <BuscadorSocio socios={socios} cargando={cargandoSocios} error={errorSocios} seleccionado={socio}
                  onSeleccionar={elegirSocio} permitirCambiar={!modoEdicion && !creando}
                  detalle={(s) => (s.aptoMedicoVigente === undefined ? '' : s.aptoMedicoVigente ? 'Apto vigente' : 'Sin apto vigente')} />
              )}
              {socioInactivo && (
                <Aviso tipo="error" className="mt-2">El socio no está activo: no se le puede crear una rutina.</Aviso>
              )}
            </div>

            <div className={tarjeta}>
              {/* Lo que cambia cuánto confiar en la ficha va siempre a la vista, como etiqueta al lado del título */}
              <div className="flex flex-wrap items-center gap-x-2 gap-y-1 mb-2">
                <h2 className="text-base font-bold text-slate-800 flex items-center gap-2"><FileText className="w-5 h-5 text-rose-500" /> Ficha médica</h2>
                {ficha.estado === 'ok' && ficha.sinConfirmar && (
                  <Link to="/socios/aptos" title="El apto médico espera revisión: leelo y aprobalo en Aptos a revisar"
                    className="text-xs font-semibold px-2 py-0.5 rounded-full bg-amber-50 text-amber-800 border border-amber-200 underline underline-offset-2">
                    Sin confirmar
                  </Link>
                )}
                {socio?.aptoMedicoVigente === false && (
                  <span className="text-xs font-semibold px-2 py-0.5 rounded-full bg-amber-50 text-amber-800 border border-amber-200">Apto no vigente</span>
                )}
              </div>
              {!socio ? (
                <p className="text-sm text-slate-500">Elegí un socio para ver sus patologías.</p>
              ) : ficha.estado === 'cargando' || ficha.estado === 'inicial' ? (
                <p className="text-sm text-slate-500 flex items-center gap-2"><Loader2 className="w-4 h-4 animate-spin" /> Cargando ficha...</p>
              ) : ficha.estado === 'error' ? (
                <p className="text-sm text-rose-700">{ficha.error}</p>
              ) : ficha.estado === 'sin-certificado' ? (
                <Aviso tipo="alerta">No tiene certificado médico cargado: el cruce preventivo no puede detectar contraindicaciones.</Aviso>
              ) : (
                // Resumen corto (zonas y cuántos ejercicios evitar); el texto del certificado y la lista, en "Ver detalle"
                <EjerciciosAEvitar idSocio={idSocio} patologias={ficha.patologias} resumen={ficha.resumenIa} onCargados={setContraindicados} />
              )}
            </div>

            {!modoEdicion && socio && rutinaVigente && (
              <Aviso tipo="alerta">
                <p><b>{socio.nombreCompleto}</b> ya tiene la rutina activa <b>“{rutinaVigente.nombre}”</b> ({rutinaVigente.totalDias} {rutinaVigente.totalDias === 1 ? 'día' : 'días'} · {rutinaVigente.ejercicios.length} ejercicios, desde el {formatFecha(rutinaVigente.fechaCreacion)}{rutinaVigente.nombreProfesor ? <>, armada por <b>{rutinaVigente.nombreProfesor}</b></> : ''}).</p>
                <p className="mt-1">Si creás una nueva, esa pasa a <b>inactiva</b> y queda guardada.</p>
                <button onClick={() => irA({ rutina: String(rutinaVigente.idRutina) })}
                  className={`mt-2 inline-flex items-center gap-1.5 ${botonChico} bg-white border border-amber-300 rounded-lg hover:bg-amber-100`}>
                  <Pencil className="w-3.5 h-3.5" /> Editar la rutina actual
                </button>
              </Aviso>
            )}
            {deOtroProfesor && (
              <Aviso tipo="info">
                <p>Esta rutina la armó <b>{rutina.datos.nombreProfesor}</b> el {formatFecha(rutina.datos.fechaCreacion)}.
                  Podés cambiarla: los cambios se guardan sobre su rutina y el socio la ve así. Si es algo importante,
                  avisale.</p>
              </Aviso>
            )}
            {soloLectura && (
              <Aviso tipo="alerta">
                <p>Esta rutina está <b>inactiva</b> (fue reemplazada o desactivada): se conserva como historial y no se puede modificar.</p>
                <button onClick={() => irA({ nueva: '1', socio: String(rutina.datos.idSocio) })}
                  className={`mt-2 inline-flex items-center gap-1.5 ${botonChico} bg-white border border-amber-300 rounded-lg hover:bg-amber-100`}>
                  <Plus className="w-3.5 h-3.5" /> Armar una nueva
                </button>
              </Aviso>
            )}
          </aside>

          {/* Rutina por días */}
          <section className={`flex-1 min-w-0 w-full bg-white rounded-xl border border-slate-200 shadow-tarjeta`}>
            <div className="p-3 sm:p-4 border-b border-slate-100 bg-slate-50/50 rounded-t-xl">
              {!modoEdicion && (
                <div className="mb-3 flex flex-wrap items-center gap-2">
                  <label htmlFor="rutina-predeterminada" className="text-xs font-semibold text-slate-600 flex items-center gap-1.5">
                    <LayoutTemplate className="w-4 h-4 text-violet-600" /> Partir de una rutina predeterminada
                  </label>
                  <select id="rutina-predeterminada" value="" onChange={(e) => cargarPlantilla(plantillaPorId(e.target.value))}
                    disabled={!socio || ocupado || catalogo.cargando || !fichaLista || socioInactivo}
                    className={`${selectorHerramienta} flex-1 min-w-48`}>
                    <option value="">{plantillaPendiente ? `Se carga "${plantillaPendiente.nombre}" al elegir el socio` : socio ? 'Elegí una plantilla…' : 'Primero elegí el socio'}</option>
                    {PLANTILLAS.map((p) => <option key={p.id} value={p.id}>{p.nombre} · {resumenPlantilla(p)} · {p.nivel}</option>)}
                  </select>
                </div>
              )}
              {!modoEdicion && (sinConfirmar > 0 || faltantesPlantilla) && (
                <div className="mb-3 -mt-1 space-y-0.5 text-xs text-amber-800">
                  {sinConfirmar > 0 && (
                    <p role="alert" className="flex items-start gap-1.5 text-sm font-semibold text-rose-800">
                      <AlertTriangle className="w-4 h-4 mt-px shrink-0" />
                      {sinConfirmar} {sinConfirmar === 1 ? 'ejercicio contraindicado' : 'ejercicios contraindicados'} por la ficha médica:
                      cambialos, quitalos o tocá «Indicarlo igual» en cada uno. Hasta entonces no se puede crear la rutina.
                    </p>
                  )}
                  {faltantesPlantilla && (
                    <p className="flex items-start gap-1.5">
                      <AlertTriangle className="w-3.5 h-3.5 mt-px shrink-0" />
                      <span>El catálogo no tiene: {faltantesPlantilla.join(', ')}.{' '}
                        <button type="button" onClick={() => setFaltantesPlantilla(null)} className="font-semibold underline underline-offset-2">Entendido</button>
                      </span>
                    </p>
                  )}
                </div>
              )}
              <div className="grid gap-3 grid-cols-[repeat(auto-fit,minmax(min(100%,14rem),1fr))]">
                <Campo label="Nombre de la rutina" required>
                  <input type="text" value={nombre} onChange={(e) => setNombre(e.target.value)} maxLength={100}
                    placeholder="Ej.: Fuerza 3 días" disabled={!socio || soloLectura || ocupado} className={inputClass} />
                </Campo>
                <Campo label="Objetivo" ayuda={objetivoSocio && objetivo.trim() !== objetivoSocio && !soloLectura ? (
                  <>El socio eligió: <b>{objetivoSocio}</b>.{' '}
                    <button type="button" onClick={() => setObjetivo(objetivoSocio)} disabled={ocupado} className="font-semibold text-acento-700 hover:underline">Usar</button>
                  </>
                ) : null}>
                  <input type="text" value={objetivo} onChange={(e) => setObjetivo(e.target.value)} maxLength={255}
                    placeholder="Ej.: Hipertrofia" disabled={!socio || soloLectura || ocupado} className={inputClass} />
                </Campo>
              </div>
              {modoEdicion && rutina.datos && (
                <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mt-2">
                  <p className="text-xs text-slate-500">
                    Creada el {formatFecha(rutina.datos.fechaCreacion)}{rutina.datos.nombreProfesor ? ` por ${rutina.datos.nombreProfesor}` : ''} ·{' '}
                    <span className={rutina.datos.activa ? 'text-emerald-700 font-semibold' : 'text-slate-500 font-semibold'}>{rutina.datos.activa ? 'Activa' : 'Inactiva'}</span>
                  </p>
                  {datosCambiaron && !soloLectura && (
                    <div className="flex flex-wrap gap-2">
                      <button onClick={() => { setNombre(rutina.datos.nombre); setObjetivo(rutina.datos.objetivo || ''); }} disabled={ocupado} className={`${botonSecundario} flex-1 sm:flex-none`}>Descartar</button>
                      <button onClick={guardarDatos} disabled={ocupado} className={`${botonPrimario} flex-1 sm:flex-none`}><Save className="w-4 h-4" /> Guardar nombre y objetivo</button>
                    </div>
                  )}
                </div>
              )}
            </div>

            {/* Pestañas de días: en pantallas chicas se deslizan de costado */}
            <div className="px-3 sm:px-4 pt-3 flex items-center gap-2 overflow-x-auto pb-1 hide-scrollbar" role="tablist" aria-label="Días de la rutina"
              onKeyDown={teclasDePestanas(Array.from({ length: totalDias }, (_, i) => i + 1), dia, setDiaActivo)}>
              {Array.from({ length: totalDias }, (_, i) => i + 1).map((d) => {
                const cantidad = items.filter((i) => diaDe(i) === d).length;
                return (
                  <button key={d} role="tab" aria-selected={d === dia} tabIndex={d === dia ? 0 : -1} data-pestana={d}
                    onClick={() => setDiaActivo(d)}
                    className={`px-3.5 py-1.5 tactil:min-h-11 tactil:px-4 rounded-lg text-sm font-semibold whitespace-nowrap border transition-colors flex items-center gap-2 shrink-0 ${d === dia
                      ? 'bg-acento-600 text-white border-acento-600' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50'}`}>
                    Día {d}
                    <span className={`text-xs px-1.5 rounded-full ${d === dia ? 'bg-white/20' : 'bg-slate-100 text-slate-600'}`}>{cantidad}</span>
                  </button>
                );
              })}
              {!soloLectura && totalDias < DIAS_MAXIMOS && (
                <button onClick={agregarDia} disabled={!socio || ocupado}
                  className="px-3 py-1.5 tactil:min-h-11 tactil:px-4 rounded-lg text-sm font-semibold whitespace-nowrap border border-dashed border-slate-300 text-slate-500 hover:bg-slate-50 flex items-center gap-1.5 shrink-0 disabled:opacity-50">
                  <CalendarPlus className="w-4 h-4" /> Agregar día
                </button>
              )}
            </div>

            {/* Ejercicios del día */}
            <div className="p-3 sm:p-4 space-y-3">
              {/* Quitar el día va acá, a la vista, y no al final de las pestañas (en el celular quedaría fuera de la pantalla) */}
              <div className="flex items-center justify-between gap-3 min-h-11">
                <h3 className="font-bold text-slate-800">
                  Día {dia} <span className="font-medium text-slate-500 text-sm">· {delDia.length} {delDia.length === 1 ? 'ejercicio' : 'ejercicios'}</span>
                  {!soloLectura && delDia.length > 1 && (
                    <span className="hidden sm:inline font-normal text-slate-500 text-xs"> · arrastrá <GripVertical className="inline w-3.5 h-3.5 -mt-0.5" aria-hidden="true" /> para cambiar el orden</span>
                  )}
                </h3>
                {!soloLectura && totalDias > 1 && (
                  <button onClick={quitarDia} disabled={ocupado}
                    className="px-3 py-1.5 tactil:min-h-11 rounded-lg text-sm font-semibold whitespace-nowrap text-rose-700 hover:bg-rose-50 flex items-center gap-1.5 disabled:opacity-50">
                    <Trash2 className="w-4 h-4" /> Quitar este día
                  </button>
                )}
              </div>
              {delDia.length === 0 ? (
                <Vacio icono={Dumbbell} titulo={`El Día ${dia} no tiene ejercicios`}>
                  {!soloLectura && (socio ? (
                    // Lleva directo al buscador (antes había que bajar hasta el formulario)
                    <button type="button" onClick={irAlBuscador} disabled={ocupado || socioInactivo}
                      className="mt-1 px-3 py-1.5 tactil:min-h-11 rounded-lg border border-acento-200 bg-acento-50 text-acento-700 font-semibold hover:bg-acento-100 inline-flex items-center gap-1.5 disabled:opacity-50">
                      <Plus className="w-4 h-4" /> Agregar ejercicio
                    </button>
                  ) : 'Primero elegí el socio.')}
                </Vacio>
              ) : (
                <ol ref={listaRef} className={`space-y-1 ${ocupado ? 'opacity-60' : ''} ${arrastre ? 'select-none' : ''}`}>{delDia.map(filaEjercicio)}</ol>
              )}
              {diasVacios.length > 0 && items.length > 0 && !soloLectura && (
                <p className="text-xs text-amber-700">
                  {diasVacios.length === 1 ? `El Día ${diasVacios[0]} no tiene ejercicios` : `Los días ${diasVacios.join(', ')} no tienen ejercicios`}: completalos o quitalos.
                </p>
              )}
            </div>

            {/* Agregar ejercicio */}
            {!soloLectura && (
              <div ref={agregarRef} className="mx-3 sm:mx-5 mb-3 sm:mb-3 p-3 sm:p-3 bg-slate-50 rounded-xl border border-slate-200 space-y-3 scroll-mt-3">
                <h3 className="text-sm font-bold text-slate-700">Agregar ejercicio al Día {dia}</h3>
                {ultimoAgregado && !alta.idEjercicio && (
                  <p className="text-sm text-emerald-800 bg-emerald-50 border border-emerald-200 rounded-lg px-3 py-1.5 flex items-start gap-2" role="status">
                    <CheckCircle2 className="w-4 h-4 mt-0.5 shrink-0" />
                    <span><b>{ultimoAgregado.nombre}</b> ({ultimoAgregado.detalle}) agregado al Día {ultimoAgregado.dia}. Elegí el siguiente.</span>
                  </p>
                )}
                {catalogo.error ? <ErrorCaja mensaje={catalogo.error} /> : (
                  <>
                    <Campo label="Ejercicio" required>
                      <SelectorEjercicio catalogo={catalogo.datos} cargando={catalogo.cargando} elegido={alta.idEjercicio}
                        onElegir={(id) => cambiarAlta('idEjercicio', id)} marca={marcaDe}
                        deshabilitado={!socio || ocupado || socioInactivo} />
                    </Campo>
                    <ParametrosEjercicio valores={alta} onChange={cambiarAlta} deshabilitado={!socio || ocupado || socioInactivo} />

                    {riesgosAlta.length > 0 && (
                      <div className="px-3 py-2 bg-amber-50 border border-amber-300 rounded-xl flex items-start gap-2 text-sm text-amber-900" role="alert">
                        <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0 text-amber-700" />
                        <p>
                          <b>Contraindicado por {motivoDe(alta.idEjercicio, riesgosAlta).toLowerCase()}</b>
                          <span className="text-amber-800"> ({riesgosAlta.map(comoOracion).join(', ')}). Si lo agregás igual, queda registrado.</span>
                        </p>
                      </div>
                    )}
                    {errorAlta && <p className="text-sm text-rose-700" role="alert">{errorAlta}</p>}

                    <div className="flex flex-col sm:flex-row justify-end gap-2">
                      {riesgosAlta.length > 0 && (
                        <button onClick={() => cambiarAlta('idEjercicio', '')} disabled={ocupado} className={`${botonSecundario} bg-white`}>Elegir otro</button>
                      )}
                      {riesgosAlta.length > 0 ? (
                        <button onClick={() => agregar(true)} disabled={ocupado}
                          className="px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-white bg-alerta hover:bg-alerta-oscuro disabled:opacity-50 rounded-lg flex items-center justify-center gap-2">
                          <ShieldAlert className="w-4 h-4" /> Agregar igual
                        </button>
                      ) : (
                        <button onClick={() => agregar(false)} disabled={!socio || !alta.idEjercicio || validando || ocupado || socioInactivo} className={botonPrimario}>
                          {validando || ocupado ? <Loader2 className="w-4 h-4 animate-spin" /> : <Plus className="w-4 h-4" />}
                          {validando ? 'Revisando ficha médica...' : `Agregar al Día ${dia}`}
                        </button>
                      )}
                    </div>
                  </>
                )}
              </div>
            )}

            {/* Pie */}
            <div className="px-3 sm:px-4 py-2.5 border-t border-slate-100 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <p className="text-sm text-slate-500">
                {totalDias} {totalDias === 1 ? 'día' : 'días'} · {items.length} {items.length === 1 ? 'ejercicio' : 'ejercicios'}
                {ocupado && <span className="inline-flex items-center gap-1 ml-2 text-acento-600"><Loader2 className="w-3.5 h-3.5 animate-spin" /> Guardando...</span>}
              </p>
              {modoEdicion ? (
                <button onClick={cerrar} disabled={ocupado} className={botonSecundario}>Listo, cerrar</button>
              ) : (
                <button onClick={crear} disabled={!socio || creando || borrador.length === 0 || socioInactivo || sinConfirmar > 0}
                  title={sinConfirmar > 0 ? 'Hay ejercicios contraindicados sin confirmar' : undefined} className={botonPrimario}>
                  {creando ? <Loader2 className="w-4 h-4 animate-spin" /> : <Save className="w-4 h-4" />}
                  {creando ? 'Creando rutina...' : 'Crear rutina'}
                </button>
              )}
            </div>
          </section>
        </div>
      )}

      {editando && (
        <Modal
          titulo={`Editar: ${editando.item.nombreEjercicio}`}
          subtitulo={`${nombreGrupo(editando.item.grupoMuscular)} · Día ${diaDe(editando.item)}`}
          onClose={() => { if (!editando.guardando) setEditando(null); }}
          ancho="max-w-2xl"
          pie={(
            <>
              <button onClick={() => setEditando(null)} disabled={editando.guardando} className={botonSecundario}>Cancelar</button>
              <button onClick={guardarEdicion} disabled={editando.guardando} className={botonPrimario}>
                {editando.guardando ? <Loader2 className="w-4 h-4 animate-spin" /> : <Save className="w-4 h-4" />} Guardar
              </button>
            </>
          )}
        >
          <div className="space-y-3">
            <Campo label="Día" ayuda="Si lo pasás a otro día, queda al final de ese día.">
              <select value={editando.valores.diaNumero} className={inputClass}
                onChange={(e) => setEditando((ed) => ({ ...ed, valores: { ...ed.valores, diaNumero: e.target.value } }))}>
                {opcionesDia.map((d) => <option key={d} value={d}>Día {d}{d > totalDias ? ' (nuevo)' : ''}</option>)}
              </select>
            </Campo>
            <ParametrosEjercicio valores={editando.valores} deshabilitado={editando.guardando}
              onChange={(campo, valor) => setEditando((ed) => ({ ...ed, error: '', valores: { ...ed.valores, [campo]: valor } }))} />
            {editando.error && <p className="text-sm text-rose-700" role="alert">{editando.error}</p>}
          </div>
        </Modal>
      )}
      <VistaPreviaGif hover={hoverFila} />
    </>,
  );
};

// Pasar de una rutina a otra (o a una nueva) arranca el constructor de cero. onCerrar: cerrar la ventana (Rutinas)
const ConstructorRutinas = ({ onCerrar }) => {
  const [params] = useSearchParams();
  return <Constructor key={params.get('rutina') || 'nueva'} onCerrar={onCerrar} />;
};

export default ConstructorRutinas;
