package com.summit.backend.dto;

import java.util.List;

/**
 * Ejercicios del catálogo que el socio debería evitar según la regla firme (sus patologías contra las
 * contraindicaciones de cada ejercicio, con el diccionario de sinónimos de ZonasDelCuerpo). Lo usa el constructor
 * de rutinas: muestra la lista y marca esos ejercicios en el buscador.
 *
 * @param patologias las patologías del certificado actual del socio (null si no tiene)
 * @param zonas      las etiquetas que salen de esas patologías (RODILLA, CARDIACO...)
 * @param ejercicios los ejercicios en riesgo; incluye los ocultos (visible = false) porque una rutina vieja puede
 *                   tenerlos, pero la lista del constructor muestra solo los visibles
 * @param mensaje    explicación corta para el profesor
 * @param avisos     recomendaciones generales de esas condiciones (ASMA no tiene ejercicios para evitar, pero sí
 *                   cuidados: entrada en calor, broncodilatador a mano)
 */
public record EjerciciosAEvitarDTO(String patologias, List<String> zonas, List<Ejercicio> ejercicios, String mensaje,
                                   List<String> avisos) {

    /**
     * @param riesgos las patologías del socio que chocan con el ejercicio
     * @param zonas   las contraindicaciones del ejercicio que se activaron (por ejemplo RODILLA)
     * @param precaucion true si no está contraindicado sino que se puede hacer con cuidado (etiquetas con "~" en el
     *                   catálogo: el curl femoral con una condromalacia, la plancha con extrasístoles aisladas)
     */
    public record Ejercicio(Long idEjercicio, String nombre, String grupoMuscular, List<String> riesgos,
                            List<String> zonas, boolean visible, boolean precaucion) {
    }
}
