// Para los tests (npm test): el código importa sin extensión (import ... from './api'), como lo permite Vite. Node
// exige la extensión, así que acá se prueba con .js y .jsx antes de dar el import por perdido.
const EXTENSIONES = ['.js', '.jsx'];

export async function resolve(especificador, contexto, siguiente) {
  try {
    return await siguiente(especificador, contexto);
  } catch (error) {
    const relativo = especificador.startsWith('./') || especificador.startsWith('../');
    if (error?.code !== 'ERR_MODULE_NOT_FOUND' || !relativo) throw error;
    for (const extension of EXTENSIONES) {
      try {
        return await siguiente(especificador + extension, contexto);
      } catch {
        // probar la siguiente
      }
    }
    throw error;
  }
}
