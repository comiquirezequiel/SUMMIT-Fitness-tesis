// Pitido del control de acceso: recepción suele estar mirando al socio y no la pantalla, así que el resultado también se
// oye. Permitido: un tono agudo y corto. Denegado: dos tonos graves más largos (se distinguen sin mirar). Se arma con Web
// Audio, sin archivos de sonido. Cada puesto lo puede apagar (queda guardado en ese navegador).

const CLAVE = 'summit.sonidoIngreso';
let contexto = null;

const leerPreferencia = () => {
  try {
    return localStorage.getItem(CLAVE) !== 'no';
  } catch {
    return true;
  }
};

let activo = leerPreferencia();

export const sonidoActivo = () => activo;

export const cambiarSonido = (valor) => {
  activo = valor;
  try {
    localStorage.setItem(CLAVE, valor ? 'si' : 'no');
  } catch {
    // sin almacenamiento: vale hasta que se recargue la página
  }
};

const tono = (ctx, frecuencia, desde, duracion, forma) => {
  const oscilador = ctx.createOscillator();
  const volumen = ctx.createGain();
  oscilador.type = forma;
  oscilador.frequency.value = frecuencia;
  // Entra y sale suave: sin el "clic" de cortar la onda de golpe
  volumen.gain.setValueAtTime(0.0001, ctx.currentTime + desde);
  volumen.gain.exponentialRampToValueAtTime(0.2, ctx.currentTime + desde + 0.02);
  volumen.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + desde + duracion);
  oscilador.connect(volumen).connect(ctx.destination);
  oscilador.start(ctx.currentTime + desde);
  oscilador.stop(ctx.currentTime + desde + duracion + 0.02);
};

/** Suena el resultado de un ingreso: permitido (true) o denegado (false). No hace nada si el puesto lo apagó. */
export const sonarIngreso = (permitido) => {
  if (!activo) return;
  try {
    const Contexto = window.AudioContext || window.webkitAudioContext;
    if (!Contexto) return;
    contexto = contexto || new Contexto();
    // El navegador lo deja suspendido hasta que la persona interactúa con la página: se intenta reanudar
    if (contexto.state === 'suspended') contexto.resume().catch(() => {});
    if (permitido) {
      tono(contexto, 880, 0, 0.15, 'sine');
    } else {
      tono(contexto, 330, 0, 0.22, 'square');
      tono(contexto, 220, 0.28, 0.32, 'square');
    }
  } catch {
    // Sin audio (navegador viejo o bloqueado): la pantalla sigue mostrando el resultado
  }
};
