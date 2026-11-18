// Rutinas predeterminadas: plantillas para asignar rápido una rutina armada y después ajustarla al socio.
// Se cargan en el constructor como un borrador más: el cruce con la ficha médica marca igual los ejercicios
// contraindicados y nada se guarda hasta "Crear rutina".
// Los ejercicios se buscan por nombre en el catálogo del gimnasio (sin mayúsculas ni tildes). Los que no estén se
// saltean y se avisa cuáles. Repeticiones, descanso (segundos) y notas con los mismos rangos que el formulario.
import { normalizar } from './comun';

const ej = (nombre, series, repeticiones, descansoSegundos, observaciones = null) =>
  ({ nombre, series, repeticiones, descansoSegundos, observaciones });

// Bloques reutilizables de calentamiento, movilidad, activación cardiorrespiratoria y zona media (core/abdomen)
const CAL_PLANCHA = ej('Plancha frontal', 3, 30, 45, 'Calentamiento / Core: sostener 30 segundos por serie');
const CAL_PLANCHA_LAT = ej('Plancha lateral', 3, 25, 45, 'Calentamiento / Core: 25 segundos por lado');
const CAL_CRUNCH = ej('Crunch abdominal', 3, 15, 45, 'Calentamiento / Abdomen: controlando la fase excéntrica');
const CAL_CRUNCH_POLEA = ej('Crunch abdominal de rodillas en polea', 3, 15, 45, 'Calentamiento / Abdomen: flexión espinal controlada');
const CAL_GIROS_RUSOS = ej('Giros rusos (Russian Twist)', 3, 20, 45, 'Calentamiento / Abdomen y cardio metabólico: ritmo dinámico');
const CAL_BANDA_X = ej('Caminata lateral con banda elástica en X', 3, 20, 45, 'Calentamiento / Activación dinámica y cardio ligero');
const CAL_TALONES = ej('Caminata sobre talones', 3, 30, 40, 'Calentamiento / Activación tibial y movilidad de tobillo');
const CAL_PALLOF = ej('Press Pallof medio arrodillado en polea', 3, 12, 45, 'Calentamiento / Core anti-rotación: 12 reps por lado');
const CAL_WOODCHOPPER = ej('Leñador diagonal en polea (Woodchopper)', 3, 15, 45, 'Calentamiento / Core dinámico y activación metabólica');
const CAL_FACE_PULL = ej('Face Pull de pie en polea alta con cuerda', 3, 15, 45, 'Calentamiento / Activación escapular y manguito rotador');
const CAL_FITBALL = ej('Hiperextensiones lumbares sobre fitball', 3, 15, 45, 'Calentamiento / Activación lumbar y cadena posterior');
const CAL_PUSHUPS = ej('Flexiones de brazos (Push-ups)', 3, 12, 45, 'Calentamiento / Activación general de torso');
const CAL_RUEDA = ej('Rueda abdominal de rodillas', 3, 10, 60, 'Activación de abdomen / Core anti-extensión');
const CAL_ELEV_PIERNAS = ej('Elevación de piernas rectas colgado en barra', 3, 12, 60, 'Abdomen / Core inferior');

export const PLANTILLAS = [
  {
    id: 'aumento-masa-4',
    nombre: 'Aumento de Masa Muscular (Torso / Piernas 4 días)',
    objetivo: 'Aumento de masa muscular',
    nivel: 'Intermedio',
    descripcion: 'Frecuencia 2 en torso y piernas con alto volumen mecánico para maximizar la hipertrofia.',
    dias: [
      [
        CAL_FACE_PULL, CAL_PLANCHA, CAL_CRUNCH,
        ej('Press de banca plano', 4, 8, 120),
        ej('Remo con barra', 4, 8, 120),
        ej('Press inclinado con mancuernas', 3, 10, 90),
        ej('Jalón al pecho', 3, 10, 90),
        ej('Elevaciones laterales con mancuernas', 3, 12, 60),
        ej('Press francés con barra', 3, 10, 75),
        ej('Curl de bíceps con barra', 3, 10, 75),
      ],
      [
        CAL_BANDA_X, CAL_FITBALL, CAL_PLANCHA_LAT,
        ej('Sentadilla con barra', 4, 8, 120),
        ej('Peso muerto rumano', 4, 10, 120),
        ej('Prensa de piernas', 3, 12, 90),
        ej('Curl femoral acostado', 3, 12, 75),
        ej('Extensión de cuádriceps en máquina', 3, 12, 60),
        ej('Elevación de talones de pie', 4, 15, 45),
      ],
      [
        CAL_PUSHUPS, CAL_PALLOF, CAL_CRUNCH_POLEA,
        ej('Press militar con barra', 4, 8, 120),
        ej('Dominadas', 4, 8, 120),
        ej('Press de banca declinado con mancuernas', 3, 10, 90),
        ej('Remo en barra T con apoyo pectoral', 3, 10, 90),
        ej('Aperturas en máquina contractora (Pec Deck)', 3, 12, 60),
        ej('Extensión de tríceps en polea', 3, 12, 60),
        ej('Curl martillo con mancuernas', 3, 12, 60),
      ],
      [
        CAL_BANDA_X, CAL_TALONES, CAL_ELEV_PIERNAS,
        ej('Hip thrust con barra', 4, 10, 120),
        ej('Sentadilla búlgara con mancuernas', 3, 10, 90),
        ej('Curl femoral sentado en máquina', 3, 12, 75),
        ej('Prensa de piernas', 3, 15, 90),
        ej('Abducción de cadera sentado en máquina', 3, 15, 60),
        ej('Elevación de talones sentado en máquina de discos', 4, 15, 45),
      ],
    ],
  },
  {
    id: 'expansion-torax-3',
    nombre: 'Expansión del Tórax y Espalda en V (3 días)',
    objetivo: 'Expansión del tórax',
    nivel: 'Intermedio',
    descripcion: 'Énfasis en serratos, amplitud dorsal, caja torácica, pectorales y deltoides con trabajo de elongación bajo carga.',
    dias: [
      [
        CAL_FACE_PULL, CAL_PUSHUPS, CAL_PLANCHA,
        ej('Press de banca inclinado con barra', 4, 10, 90),
        ej('Dominadas', 4, 8, 120),
        ej('Aperturas inclinadas con mancuernas', 3, 12, 75, 'Máximo estiramiento pectoral en la fase excéntrica'),
        ej('Pullover en banco inclinado con polea alta', 4, 12, 75, 'Inspirar profundo al llevar los brazos atrás'),
        ej('Pullover a un brazo en polea alta para serrato', 3, 12, 60),
        ej('Elevaciones laterales con mancuernas', 4, 15, 60),
        ej('Fondos en paralelas', 3, 10, 90),
      ],
      [
        CAL_BANDA_X, CAL_CRUNCH, CAL_FITBALL,
        ej('Sentadilla con barra', 4, 10, 120, 'Respiración profunda entre repeticiones'),
        ej('Peso muerto rumano', 3, 10, 90),
        ej('Prensa de piernas', 3, 12, 90),
        ej('Pullover sentado en polea con barra', 3, 12, 75),
        ej('Curl femoral acostado', 3, 12, 60),
        ej('Elevación de gemelos tipo burro en máquina', 4, 15, 45),
      ],
      [
        CAL_FACE_PULL, CAL_PALLOF, CAL_ELEV_PIERNAS,
        ej('Press de banca plano con mancuernas', 4, 10, 90),
        ej('Jalón al pecho', 4, 10, 90),
        ej('Aperturas declinadas con mancuernas', 3, 12, 75),
        ej('Pullover en polea alta con brazos rectos', 4, 12, 60),
        ej('Remo sentado en polea baja con agarre en V', 3, 10, 90),
        ej('Press Arnold sentado con mancuernas', 3, 10, 90),
        ej('Curl de bíceps en banco inclinado con mancuernas', 3, 12, 60),
      ],
    ],
  },
  {
    id: 'ligereza-agilidad-3',
    nombre: 'Ligereza, Movilidad y Control Corporal (3 días)',
    objetivo: 'Ligereza',
    nivel: 'Principiante',
    descripcion: 'Entrenamiento fluido con peso corporal, poleas y cargas libres moderadas para ganar agilidad, coordinación y estabilidad sin rigidez.',
    dias: [
      [
        CAL_BANDA_X, CAL_TALONES, CAL_PLANCHA,
        ej('Zancada frontal con mancuernas', 3, 12, 60, 'Paso fluido y control de rodilla'),
        ej('Flexiones de brazos (Push-ups)', 3, 15, 60),
        ej('Remo invertido en barra fija', 3, 12, 60),
        ej('Elevación lateral a un brazo en polea baja', 3, 15, 45),
        ej('Abducción de cadera en polea', 3, 15, 45),
        ej('Elevación tibial de espalda a la pared', 3, 20, 45),
      ],
      [
        CAL_WOODCHOPPER, CAL_GIROS_RUSOS, CAL_PLANCHA_LAT,
        ej('Sentadilla búlgara con mancuernas', 3, 10, 75),
        ej('Dominadas', 3, 8, 90, 'Usar asistencia si es necesario para mantener fluidez'),
        ej('Fondos en banco para tríceps', 3, 12, 60),
        ej('Face Pull de pie en polea alta con cuerda', 3, 15, 45),
        ej('Extensión de cadera de pie en polea baja', 3, 15, 45),
        ej('Curl martillo con cuerda en polea baja', 3, 15, 45),
        ej('Elevación de talones de pie', 3, 20, 45),
      ],
      [
        CAL_BANDA_X, CAL_PALLOF, CAL_CRUNCH,
        ej('Zancada lateral con mancuernas', 3, 12, 60, 'Amplitud de cadera controlada'),
        ej('Puente de glúteos en suelo con barra', 3, 15, 60),
        ej('Press militar de pie con mancuernas', 3, 12, 60),
        ej('Remo Kayak en polea alta (Thibaudeau Kayak Row)', 3, 12, 60),
        ej('Flexiones diamante', 3, 10, 60),
        ej('Dorsiflexión de tobillo en polea baja', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'fuerza-maxima-3',
    nombre: 'Fuerza Base 5×5 y Levantamientos Pesados (3 días)',
    objetivo: 'Fuerza',
    nivel: 'Avanzado',
    descripcion: 'Enfoque en sobrecarga progresiva sobre ejercicios multiarticulares con bajas repeticiones, descansos largos y accesorios de soporte.',
    dias: [
      [
        CAL_BANDA_X, CAL_FACE_PULL, CAL_PLANCHA,
        ej('Sentadilla con barra', 5, 5, 180, 'Carga pesada, técnica estricta'),
        ej('Press de banca plano', 5, 5, 180),
        ej('Remo con barra', 5, 5, 150),
        ej('Fondos en paralelas para tríceps', 3, 8, 120),
        ej('Curl de bíceps con barra', 3, 8, 90),
        ej('Elevación de talones de pie', 4, 12, 60),
      ],
      [
        CAL_FITBALL, CAL_PALLOF, CAL_RUEDA,
        ej('Peso muerto con barra', 5, 5, 180, 'Pausa completa en el suelo entre repeticiones'),
        ej('Press militar con barra', 5, 5, 150),
        ej('Dominadas', 4, 6, 150),
        ej('Press de banca con barra agarre cerrado', 4, 8, 120),
        ej('Buenos días con barra (Good Morning)', 3, 8, 120),
        ej('Apretón de pinza para agarre (Hand Grip)', 4, 15, 60),
      ],
      [
        CAL_BANDA_X, CAL_FACE_PULL, CAL_ELEV_PIERNAS,
        ej('Sentadilla sumo con barra', 5, 5, 180),
        ej('Press de banca inclinado con barra', 5, 5, 150),
        ej('Peso muerto parcial en jaula (Rack Pull)', 4, 6, 180),
        ej('Hip thrust con barra', 4, 8, 120),
        ej('Encogimiento de hombros con barra', 4, 8, 90),
        ej('Rodillo de muñeca para antebrazos (Wrist Roller)', 3, 10, 60),
      ],
    ],
  },
  {
    id: 'deficit-calorico-4',
    nombre: 'Déficit Calórico y Gasto Metabólico (4 días)',
    objetivo: 'Déficit calórico',
    nivel: 'Intermedio',
    descripcion: 'Alta densidad de entrenamiento con descansos cortos (45-60 s) y ejercicios compuestos para maximizar el gasto energético preservando el músculo.',
    dias: [
      [
        CAL_GIROS_RUSOS, CAL_BANDA_X, CAL_PLANCHA,
        ej('Sentadilla con barra', 4, 12, 60),
        ej('Press inclinado con mancuernas', 4, 12, 60),
        ej('Remo sentado en polea baja con agarre en V', 4, 15, 45),
        ej('Zancada frontal con mancuernas', 3, 12, 60),
        ej('Elevaciones laterales con mancuernas', 3, 15, 45),
        ej('Extensión de tríceps sobre la cabeza con cuerda en polea alta', 3, 15, 45),
      ],
      [
        CAL_WOODCHOPPER, CAL_CRUNCH, CAL_TALONES,
        ej('Peso muerto rumano', 4, 12, 60),
        ej('Press de pecho sentado en máquina', 4, 15, 45),
        ej('Jalón al pecho', 4, 15, 45),
        ej('Prensa de piernas', 4, 15, 60),
        ej('Face Pull de pie en polea alta con cuerda', 3, 15, 45),
        ej('Curl de bíceps alterno con mancuernas', 3, 15, 45),
        ej('Elevación de talones de pie con mancuernas', 3, 20, 30),
      ],
      [
        CAL_PUSHUPS, CAL_GIROS_RUSOS, CAL_PLANCHA_LAT,
        ej('Hip thrust con barra', 4, 12, 60),
        ej('Press militar de pie con mancuernas', 4, 12, 60),
        ej('Remo con mancuerna a una mano', 4, 12, 60),
        ej('Extensión de cuádriceps en máquina', 3, 15, 45),
        ej('Curl femoral acostado', 3, 15, 45),
        ej('Fondos en banco para tríceps', 3, 15, 45),
      ],
      [
        CAL_BANDA_X, CAL_CRUNCH_POLEA, CAL_ELEV_PIERNAS,
        ej('Peso muerto sumo con barra', 4, 12, 60),
        ej('Flexiones de brazos declinadas', 3, 15, 45),
        ej('Jalón al pecho con agarre neutro cerrado (barra V)', 4, 12, 60),
        ej('Sentadilla búlgara con mancuernas', 3, 12, 60),
        ej('Pájaros de pie inclinado con mancuernas', 3, 15, 45),
        ej('Curl martillo con cuerda en polea baja', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'full-body-salud-3',
    nombre: 'Full Body Salud y Adaptación (3 días)',
    objetivo: 'Salud general',
    nivel: 'Principiante',
    descripcion: 'Cuerpo completo en cada sesión con selección de ejercicios seguros y balanceados para principiantes o retorno al gimnasio.',
    dias: [
      [
        CAL_BANDA_X, CAL_PLANCHA, CAL_CRUNCH,
        ej('Prensa de piernas', 3, 12, 90),
        ej('Press de pecho sentado en máquina', 3, 12, 75),
        ej('Jalón al pecho', 3, 12, 75),
        ej('Curl femoral sentado en máquina', 3, 12, 60),
        ej('Elevaciones laterales en máquina', 3, 12, 60),
        ej('Extensión de tríceps en polea', 3, 12, 60),
      ],
      [
        CAL_TALONES, CAL_FITBALL, CAL_PLANCHA_LAT,
        ej('Puente de glúteos en suelo con barra', 3, 12, 75),
        ej('Press inclinado con mancuernas', 3, 10, 90),
        ej('Remo sentado en máquina', 3, 12, 75),
        ej('Extensión de cuádriceps en máquina', 3, 12, 60),
        ej('Face Pull de pie en polea alta con cuerda', 3, 15, 60),
        ej('Curl de bíceps con barra', 3, 12, 60),
      ],
      [
        CAL_BANDA_X, CAL_PALLOF, CAL_CRUNCH,
        ej('Zancada frontal con mancuernas', 3, 10, 75),
        ej('Peso muerto rumano', 3, 10, 90),
        ej('Press de banca plano con mancuernas', 3, 10, 90),
        ej('Remo sentado en polea baja con agarre en V', 3, 12, 75),
        ej('Press militar de pie con mancuernas', 3, 10, 75),
        ej('Elevación de talones de pie', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'push-pull-legs-3',
    nombre: 'Push / Pull / Legs (Empuje, Tracción y Piernas - 3 días)',
    objetivo: 'Hipertrofia',
    nivel: 'Intermedio',
    descripcion: 'División clásica por patrones de movimiento para trabajar cada cadena muscular sin interferencia y con gran estímulo.',
    dias: [
      [
        CAL_PUSHUPS, CAL_FACE_PULL, CAL_PLANCHA,
        ej('Press de banca plano', 4, 8, 120),
        ej('Press inclinado con mancuernas', 3, 10, 90),
        ej('Press militar con barra', 3, 10, 90),
        ej('Aperturas en máquina contractora (Pec Deck)', 3, 12, 60),
        ej('Elevaciones laterales con mancuernas', 4, 15, 60),
        ej('Extensión de tríceps en polea', 3, 12, 60),
        ej('Fondos en banco para tríceps', 3, 12, 60),
      ],
      [
        CAL_FITBALL, CAL_PALLOF, CAL_CRUNCH_POLEA,
        ej('Dominadas', 4, 8, 120),
        ej('Remo con barra', 4, 8, 120),
        ej('Jalón al pecho con agarre neutro cerrado (barra V)', 3, 10, 90),
        ej('Aperturas posteriores en máquina con agarre prono', 3, 15, 60),
        ej('Encogimiento de hombros con mancuernas', 3, 12, 60),
        ej('Curl predicador con barra', 3, 10, 60),
        ej('Curl martillo con mancuernas', 3, 12, 60),
      ],
      [
        CAL_BANDA_X, CAL_TALONES, CAL_ELEV_PIERNAS,
        ej('Sentadilla con barra', 4, 8, 120),
        ej('Peso muerto rumano', 4, 10, 120),
        ej('Prensa de piernas', 3, 12, 90),
        ej('Extensión de cuádriceps en máquina', 3, 12, 60),
        ej('Curl femoral acostado', 3, 12, 60),
        ej('Hip thrust con barra', 3, 12, 90),
        ej('Extensión de gemelos en prensa', 4, 15, 45),
      ],
    ],
  },
  {
    id: 'especializacion-gluteos-piernas-3',
    nombre: 'Especialización Glúteos y Tren Inferior (3 días)',
    objetivo: 'Estética tren inferior',
    nivel: 'Intermedio',
    descripcion: 'Foco prioritario en glúteo mayor, medio, isquiosurales y cuádriceps con recordatorio de tren superior.',
    dias: [
      [
        CAL_BANDA_X, CAL_PLANCHA, CAL_CRUNCH,
        ej('Hip thrust con barra', 4, 10, 120),
        ej('Sentadilla búlgara con mancuernas', 4, 10, 90),
        ej('Peso muerto rumano', 3, 10, 90),
        ej('Abducción de cadera sentado en máquina', 3, 15, 60),
        ej('Patada de glúteo de pie en máquina', 3, 15, 60),
        ej('Elevación de talones de pie', 3, 15, 45),
      ],
      [
        CAL_FACE_PULL, CAL_PALLOF, CAL_PLANCHA_LAT,
        ej('Prensa de piernas', 4, 12, 90),
        ej('Curl femoral sentado en máquina', 3, 12, 75),
        ej('Extensión de cuádriceps en máquina', 3, 12, 60),
        ej('Aducción en máquina', 3, 15, 60),
        ej('Jalón al pecho', 3, 12, 75),
        ej('Press de pecho inclinado sentado en máquina', 3, 12, 75),
        ej('Elevaciones laterales con mancuernas', 3, 15, 60),
      ],
      [
        CAL_BANDA_X, CAL_FITBALL, CAL_GIROS_RUSOS,
        ej('Peso muerto sumo con barra', 4, 8, 120),
        ej('Puente de glúteos en suelo con barra', 4, 12, 90),
        ej('Zancada frontal con mancuernas', 3, 12, 75),
        ej('Curl femoral acostado', 3, 12, 60),
        ej('Abducción de cadera lateral en máquina', 3, 15, 60),
        ej('Extensión de cadera de pie en polea baja', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'postura-espalda-sana-3',
    nombre: 'Higiene Postural, Core y Estabilidad Articular (3 días)',
    objetivo: 'Salud articular y postura',
    nivel: 'Principiante',
    descripcion: 'Fortalecimiento de la faja lumbo-abdominal, retractores escapulares y glúteo medio sin cargas axiales severas.',
    dias: [
      [
        CAL_BANDA_X, CAL_FACE_PULL, CAL_PLANCHA,
        ej('Remo sentado en máquina', 3, 12, 75, 'Enfocar en juntar escápulas al final'),
        ej('Jalón al pecho con agarre neutro cerrado (barra V)', 3, 12, 75),
        ej('Press de pecho sentado en máquina', 3, 12, 75),
        ej('Puente de glúteos en suelo con barra', 3, 12, 75),
        ej('Aperturas posteriores en máquina con agarre prono', 3, 15, 60),
        ej('Extensión lumbar sentado en máquina', 3, 15, 60, 'Movimiento lento y controlado'),
      ],
      [
        CAL_TALONES, CAL_PALLOF, CAL_PLANCHA_LAT,
        ej('Prensa de piernas', 3, 12, 90, 'Sin despegar la zona lumbar del respaldo'),
        ej('Curl femoral sentado en máquina', 3, 12, 60),
        ej('Abducción de cadera sentado en máquina', 3, 15, 60),
        ej('Remo en barra T con apoyo pectoral', 3, 12, 75),
        ej('Elevación tibial a una pierna con banda elástica', 3, 15, 45),
        ej('Elevación de puntas de pie sentado con mancuerna', 3, 15, 45),
      ],
      [
        CAL_BANDA_X, CAL_FITBALL, CAL_FACE_PULL,
        ej('Remo invertido en barra fija', 3, 10, 75),
        ej('Pullover a un brazo en polea alta para serrato', 3, 12, 60),
        ej('Plancha lateral con abducción de cadera', 3, 12, 60),
        ej('Extensión de cadera de pie en polea baja', 3, 15, 45),
        ej('Encogimiento de hombros en banco inclinado con mancuernas', 3, 12, 60),
        ej('Extensión de tríceps a un brazo en polea alta', 3, 12, 60),
        ej('Curl de bíceps alterno con mancuernas', 3, 12, 60),
      ],
    ],
  },
  {
    id: 'arnold-split-4',
    nombre: 'Especialización Torso Estético (Pecho-Espalda / Hombros-Brazos / Piernas - 4 días)',
    objetivo: 'Aumento de masa muscular',
    nivel: 'Avanzado',
    descripcion: 'Inspirada en el clásico Arnold Split: agonistas-antagonistas de torso para máxima congestión, día exclusivo de hombros y brazos, y dos sesiones intensas.',
    dias: [
      [
        CAL_PUSHUPS, CAL_FACE_PULL, CAL_CRUNCH_POLEA,
        ej('Press de banca plano', 4, 8, 120),
        ej('Dominadas', 4, 8, 120),
        ej('Press inclinado con mancuernas', 4, 10, 90),
        ej('Remo con barra', 4, 10, 90),
        ej('Aperturas inclinadas con mancuernas', 3, 12, 60),
        ej('Pullover de pie en polea alta con cuerda', 3, 15, 60),
        ej('Encogimiento de hombros en máquina de discos', 3, 12, 60),
      ],
      [
        CAL_PALLOF, CAL_PLANCHA, CAL_ELEV_PIERNAS,
        ej('Press Arnold sentado con mancuernas', 4, 10, 90),
        ej('Elevaciones laterales con mancuernas', 4, 15, 60),
        ej('Pájaros de pie inclinado con mancuernas', 3, 15, 60),
        ej('Curl de bíceps con barra', 4, 10, 75),
        ej('Press francés con barra', 4, 10, 75),
        ej('Curl de arrastre (Drag Curl) con barra', 3, 12, 60),
        ej('Extensión de tríceps sentado a dos manos con mancuerna', 3, 12, 60),
      ],
      [
        CAL_BANDA_X, CAL_TALONES, CAL_FITBALL,
        ej('Sentadilla con barra', 4, 8, 120),
        ej('Peso muerto rumano', 4, 10, 120),
        ej('Prensa de piernas', 4, 12, 90),
        ej('Extensión de cuádriceps en máquina', 3, 15, 60),
        ej('Curl femoral acostado', 3, 12, 60),
        ej('Aducción de cadera en polea baja', 3, 15, 45),
        ej('Elevación de talones de pie', 4, 15, 45),
      ],
      [
        CAL_WOODCHOPPER, CAL_RUEDA, CAL_GIROS_RUSOS,
        ej('Press de banca declinado con barra agarre ancho', 4, 8, 120),
        ej('Remo con mancuerna a una mano', 4, 10, 90),
        ej('Press militar con barra', 4, 8, 90),
        ej('Jalón al pecho', 3, 12, 75),
        ej('Fondos en paralelas', 3, 10, 90),
        ej('Curl de bíceps en banco inclinado con mancuernas', 3, 12, 60),
        ej('Curl de muñeca supino con barra', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'tonificacion-circuito-3',
    nombre: 'Tonificación y Resistencia Metabólica (3 días)',
    objetivo: 'Déficit calórico',
    nivel: 'Principiante',
    descripcion: 'Circuitos dinámicos de cuerpo completo con altas repeticiones y pausas breves para oxidar grasas y mejorar el tono muscular.',
    dias: [
      [
        CAL_GIROS_RUSOS, CAL_BANDA_X, CAL_CRUNCH,
        ej('Prensa de piernas', 3, 15, 45),
        ej('Press inclinado con mancuernas', 3, 15, 45),
        ej('Jalón al pecho', 3, 15, 45),
        ej('Zancada frontal con mancuernas', 3, 15, 45),
        ej('Elevaciones laterales con mancuernas', 3, 15, 45),
        ej('Extensión de tríceps en polea', 3, 15, 45),
      ],
      [
        CAL_WOODCHOPPER, CAL_PLANCHA, CAL_TALONES,
        ej('Hip thrust con barra', 3, 15, 45),
        ej('Press de pecho sentado en máquina', 3, 15, 45),
        ej('Remo sentado en polea baja con agarre en V', 3, 15, 45),
        ej('Extensión de cuádriceps en máquina', 3, 15, 45),
        ej('Curl femoral acostado', 3, 15, 45),
        ej('Curl martillo con mancuernas', 3, 15, 45),
        ej('Elevación de talones de pie', 3, 20, 30),
      ],
      [
        CAL_PUSHUPS, CAL_CRUNCH_POLEA, CAL_PLANCHA_LAT,
        ej('Sentadilla con barra', 3, 12, 60),
        ej('Peso muerto rumano', 3, 12, 60),
        ej('Press de banca plano', 3, 12, 60),
        ej('Remo con barra', 3, 12, 60),
        ej('Face Pull de pie en polea alta con cuerda', 3, 15, 45),
        ej('Fondos en banco para tríceps', 3, 15, 45),
      ],
    ],
  },
  {
    id: 'powerbuilding-4',
    nombre: 'Powerbuilding Fuerza e Hipertrofia (4 días)',
    objetivo: 'Fuerza',
    nivel: 'Avanzado',
    descripcion: 'Combina un primer levantamiento pesado de fuerza (4×5) con trabajo accesorio de hipertrofia (3×10-12) en cada sesión.',
    dias: [
      [
        CAL_FACE_PULL, CAL_PUSHUPS, CAL_PLANCHA,
        ej('Press de banca plano', 4, 5, 180, 'Bloque de fuerza principal'),
        ej('Press de pecho inclinado sentado en máquina', 3, 10, 90),
        ej('Fondos en paralelas', 3, 10, 90),
        ej('Elevación lateral a un brazo en polea baja', 4, 12, 60),
        ej('Press francés con barra', 3, 10, 75),
        ej('Extensión de tríceps sobre la cabeza con cuerda en polea alta', 3, 12, 60),
      ],
      [
        CAL_BANDA_X, CAL_FITBALL, CAL_RUEDA,
        ej('Sentadilla con barra', 4, 5, 180, 'Bloque de fuerza principal'),
        ej('Prensa de piernas', 4, 10, 90),
        ej('Curl femoral acostado', 3, 12, 75),
        ej('Extensión de cuádriceps en máquina', 3, 12, 60),
        ej('Hiperextensiones lumbares a 45 grados', 3, 12, 60),
        ej('Elevación de talones sentado en máquina de discos', 4, 15, 45),
      ],
      [
        CAL_FACE_PULL, CAL_PALLOF, CAL_ELEV_PIERNAS,
        ej('Press militar con barra', 4, 5, 150, 'Bloque de fuerza principal'),
        ej('Dominadas', 4, 8, 120),
        ej('Remo en barra T con apoyo pectoral', 4, 10, 90),
        ej('Jalón al pecho con agarre neutro cerrado (barra V)', 3, 12, 75),
        ej('Encogimiento de hombros en polea baja', 3, 12, 60),
        ej('Curl de bíceps inverso con barra', 3, 12, 60),
        ej('Curl de muñeca inverso con barra', 3, 15, 45),
      ],
      [
        CAL_BANDA_X, CAL_TALONES, CAL_CRUNCH_POLEA,
        ej('Peso muerto con barra', 4, 5, 180, 'Bloque de fuerza principal'),
        ej('Hip thrust con barra', 4, 8, 120),
        ej('Sentadilla búlgara con mancuernas', 3, 10, 90),
        ej('Curl femoral sentado en máquina', 3, 12, 75),
        ej('Abducción de cadera sentado en máquina', 3, 15, 60),
        ej('Extensión de gemelos en prensa', 4, 15, 45),
      ],
    ],
  },
];

export const plantillaPorId = (id) => PLANTILLAS.find((p) => p.id === id) || null;

// "3 días · 15 ejercicios"
export const resumenPlantilla = (p) => `${p.dias.length} ${p.dias.length === 1 ? 'día' : 'días'} · ${p.dias.flat().length} ejercicios`;

/**
 * Ejercicios de la plantilla como ítems del borrador del constructor (con el ejercicio del catálogo), y los nombres
 * que el catálogo no tiene: { items, faltantes }.
 */
export const armarDesdePlantilla = (plantilla, catalogo) => {
  const porNombre = new Map(catalogo.map((e) => [normalizar(e.nombre), e]));
  const items = [];
  const faltantes = [];
  plantilla.dias.forEach((ejercicios, i) => ejercicios.forEach((e) => {
    const delCatalogo = porNombre.get(normalizar(e.nombre));
    if (!delCatalogo) {
      faltantes.push(e.nombre);
      return;
    }
    items.push({
      idEjercicio: delCatalogo.idEjercicio, nombreEjercicio: delCatalogo.nombre, grupoMuscular: delCatalogo.grupoMuscular,
      urlMedia: delCatalogo.urlMedia, diaNumero: i + 1, series: e.series, repeticiones: e.repeticiones, pesoSugeridoKg: null,
      descansoSegundos: e.descansoSegundos, observaciones: e.observaciones,
    });
  }));
  return { items, faltantes: [...new Set(faltantes)] };
};
