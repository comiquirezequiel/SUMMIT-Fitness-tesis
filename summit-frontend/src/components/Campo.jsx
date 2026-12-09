import { cloneElement, isValidElement, useId } from 'react';
import { Search } from 'lucide-react';

// tactil: (index.css) en el celular y la tablet, letra de 16 px en los campos y botones de 44 px de alto
export const inputClass =
  "w-full px-2.5 py-1.5 tactil:py-2.5 border border-slate-200 rounded-lg text-sm tactil:text-base text-slate-800 bg-white focus:outline-hidden focus:ring-2 focus:ring-acento-100 focus:border-acento-400 transition-shadow placeholder:text-slate-500 disabled:bg-slate-50";

export const botonPrimario =
  "px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-white bg-acento-600 hover:bg-acento-700 disabled:bg-acento-300 rounded-lg transition-colors flex items-center justify-center gap-1.5";

export const botonSecundario =
  "px-3 py-1.5 tactil:min-h-11 text-sm font-semibold text-slate-600 border border-slate-200 hover:bg-slate-50 rounded-lg transition-colors flex items-center justify-center gap-1.5";

// Barra de herramientas de una tabla o una pestaña (Actualizar, Exportar...): más chicos que los de un formulario
export const botonHerramienta =
  "px-2.5 py-1.5 tactil:min-h-11 text-xs font-semibold text-slate-600 bg-white border border-slate-200 hover:bg-slate-50 disabled:opacity-50 rounded-lg transition-colors flex items-center justify-center gap-1.5 whitespace-nowrap";

// Desplegable de filtro de una barra de herramientas (mismo alto que botonHerramienta)
export const selectorHerramienta =
  "px-2 py-1.5 tactil:min-h-11 text-xs font-semibold text-slate-700 bg-white border border-slate-200 hover:bg-slate-50 rounded-lg focus:outline-hidden focus:ring-2 focus:ring-acento-100";

/**
 * Para todos los buscadores: que el navegador no despliegue su lista de datos guardados (en Chrome, los correos del
 * usuario) al hacer clic. Chrome ofrece esos datos en cualquier campo que le parezca un email (alcanza con que el texto
 * de ayuda diga "email") y para eso no respeta autocomplete="off"; con un valor que no conoce, no ofrece nada.
 * El nombre "busqueda" además le dice que es un buscador y no un dato personal.
 */
export const sinSugerencias = { name: 'busqueda', autoComplete: 'busqueda', autoCorrect: 'off', spellCheck: false };

/**
 * Campo de búsqueda con la lupa adentro. El ancho lo da className (por ejemplo, w-full sm:w-64).
 */
export const Buscador = ({ valor, onChange, placeholder = 'Buscar...', className = '', etiqueta, ...props }) => (
  <div className={`relative ${className}`}>
    <Search className="w-3.5 h-3.5 text-slate-400 absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none" />
    <input type="text" {...sinSugerencias} value={valor} onChange={(e) => onChange(e.target.value)} placeholder={placeholder} aria-label={etiqueta || placeholder}
      className="w-full pl-8 pr-2.5 py-1.5 tactil:py-2.5 border border-slate-200 rounded-lg text-sm tactil:text-base bg-white focus:outline-hidden focus:ring-2 focus:ring-acento-100 focus:border-acento-400 transition-shadow placeholder:text-slate-500"
      {...props} />
  </div>
);

const CONTROLES = ['input', 'select', 'textarea'];

/**
 * Etiqueta + control de formulario + ayuda o error. Si el control es un input, select o textarea, queda asociado a su
 * etiqueta (tocarla lo enfoca y un lector de pantalla lo anuncia con su nombre, su ayuda y su error).
 */
const Campo = ({ label, required, error, ayuda, children, className = '' }) => {
  const idGenerado = useId();
  const esControl = isValidElement(children) && CONTROLES.includes(children.type);
  const id = esControl ? (children.props.id || idGenerado) : undefined;
  const idTexto = (error || ayuda) ? `${idGenerado}-texto` : undefined;
  return (
    <div className={className}>
      <label htmlFor={id} className="block text-xs font-semibold text-slate-600 mb-1 uppercase tracking-wide">
        {label} {required && <span className="text-rose-700" aria-hidden="true">*</span>}
      </label>
      {esControl
        // aria-required: el asterisco es solo visual; así el lector anuncia "obligatorio"
        ? cloneElement(children, { id, 'aria-describedby': children.props['aria-describedby'] || idTexto, 'aria-invalid': error ? true : undefined,
          'aria-required': required || children.props['aria-required'] || undefined })
        : children}
      {error
        ? <p id={idTexto} className="text-xs text-rose-700 mt-1">{error}</p>
        : ayuda && <p id={idTexto} className="text-xs text-slate-500 mt-0.5">{ayuda}</p>}
    </div>
  );
};

export default Campo;
