import { Component } from 'react';
import { AlertTriangle, RefreshCw } from 'lucide-react';

/**
 * Si una pantalla falla al dibujarse (un dato inesperado, un error de programación), React la desmonta entera y queda
 * la página en blanco. Con este límite alrededor de cada pantalla, el menú sigue andando y se muestra qué pasó, con
 * un botón para volver a cargar. El detalle va a la consola, para quien dé soporte.
 */
class LimiteDeErrores extends Component {
  state = { error: null };

  static getDerivedStateFromError(error) {
    return { error };
  }

  componentDidCatch(error, info) {
    console.error('Una pantalla falló al dibujarse', error, info?.componentStack);
  }

  render() {
    if (!this.state.error) return this.props.children;
    // Después de publicar una versión nueva, una pestaña vieja pide archivos que ya no existen
    const versionVieja = /dynamically imported module|Importing a module script failed|Failed to fetch/i.test(String(this.state.error?.message));
    return (
      <div className="p-6 max-w-lg mx-auto text-center" role="alert">
        <div className="w-11 h-11 mx-auto rounded-full bg-rose-50 text-rose-700 flex items-center justify-center mb-3">
          <AlertTriangle className="w-5 h-5" />
        </div>
        <h2 className="text-base font-bold text-slate-800">Esta pantalla no se pudo mostrar</h2>
        <p className="text-sm text-slate-600 mt-1">
          {versionVieja
            ? 'Parece que el sistema se actualizó o se cortó la conexión. Volvé a cargar la página.'
            : 'Ocurrió un error inesperado. Lo que ya guardaste no se pierde. Volvé a cargar la página; si se repite, avisale al administrador.'}
        </p>
        <button type="button" onClick={() => window.location.reload()}
          className="mt-4 inline-flex items-center gap-1.5 px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-white bg-acento-600 hover:bg-acento-700 rounded-lg">
          <RefreshCw className="w-4 h-4" /> Volver a cargar
        </button>
      </div>
    );
  }
}

export default LimiteDeErrores;
