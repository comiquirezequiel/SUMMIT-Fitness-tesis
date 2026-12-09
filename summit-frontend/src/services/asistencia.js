import { useEffect, useRef, useState } from 'react';
import { conJson, consultarSinParar, pedirJson } from './api';

/**
 * Anula un ingreso de hoy (la cámara reconoció mal a la persona, o se cargó el DNI de otro), sin preguntar: no cuenta
 * como día usado de la semana, sale de la actividad de hoy y del aviso de la barra y, si fue por reconocimiento facial,
 * se borra esa lectura. Si la persona sale de cuadro y vuelve, la cámara la puede leer de nuevo. También deshace la
 * entrada o la salida de un profesor que tomó la cámara (en los primeros minutos). Devuelve la respuesta
 * del backend ({ idLog, idUsuario, nombre, lecturaFacialBorrada }); si falla, lanza el error.
 */
export const anularIngreso = ({ idLog }) =>
  pedirJson(`/asistencia/ingresos/${idLog}/anular`, conJson('POST', {}), 'No se pudo anular el ingreso');

// ---- Aviso de ingresos de la barra de arriba ----

// La consulta queda abierta hasta 25 s y el backend contesta apenas se registra o se anula un ingreso
const ESPERA_S = 25;
const HISTORIAL_MAX = 12;
// Uno más viejo que esto (la pestaña estuvo oculta un rato) va al historial sin saltar como aviso
const AVISO_VIGENTE_MS = 2 * 60_000;

/**
 * Los ingresos que se registran en recepción, por DNI o por la cámara, para el aviso de la barra de arriba. Devuelve el
 * historial (los últimos de hoy, el más nuevo primero) y llama a alNuevo con cada ingreso que acaba de pasar:
 * { idLog, idUsuario, nombre, dni, tipo: SOCIO | PERSONAL | DESCONOCIDO, permitido, metodo: DNI | FACIAL, detalle,
 * fotoVersion, hora }. Los que recepción anula salen del historial y se avisan a alAnular (un Set de idLog). Con la
 * pestaña oculta no pregunta; al volver, lo que pasó mientras tanto queda en el historial.
 */
export const useAvisosIngreso = (activo, alNuevo, alAnular) => {
  const [historial, setHistorial] = useState([]);
  const alNuevoRef = useRef(alNuevo);
  alNuevoRef.current = alNuevo;
  const alAnularRef = useRef(alAnular);
  alAnularRef.current = alAnular;

  useEffect(() => {
    if (!activo) return undefined;
    let desde = -1;
    let sesion = null; // cambia si el backend se reinició: se empieza a contar de nuevo
    const espera = () => (desde < 0 ? 0 : ESPERA_S);

    return consultarSinParar({
      // La primera (desde=-1) trae el historial de hoy enseguida; las demás quedan esperando un ingreso nuevo
      ruta: () => `/asistencia/avisos?desde=${desde}&espera=${espera()}`,
      esperaS: espera,
      alRespuesta: (datos) => {
        const anulados = new Set(datos.anulados || []);
        if (sesion === null) {
          setHistorial([...datos.avisos].reverse());
        } else if (sesion === datos.sesion && (datos.avisos.length > 0 || anulados.size > 0)) {
          const ahora = Date.parse(datos.ahora);
          setHistorial((h) => [...[...datos.avisos].reverse(), ...h]
            .filter((a) => !anulados.has(a.idLog)).slice(0, HISTORIAL_MAX));
          const recientes = datos.avisos.filter((a) => !(ahora - Date.parse(a.fecha) > AVISO_VIGENTE_MS));
          if (recientes.length > 0) alNuevoRef.current?.(recientes);
          if (anulados.size > 0) alAnularRef.current?.(anulados);
        }
        sesion = datos.sesion;
        desde = datos.seq;
      },
    });
  }, [activo]);

  return historial;
};
