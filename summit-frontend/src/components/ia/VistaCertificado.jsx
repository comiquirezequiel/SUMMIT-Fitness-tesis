import { useEffect, useState } from 'react';
import { ExternalLink, FileText } from 'lucide-react';

/**
 * El certificado elegido, en grande, para compararlo con lo que leyó la IA (al lado de ResultadoAnalisis).
 * Recibe el archivo tal como lo eligió el usuario (todavía no se subió): se muestra desde la memoria del navegador
 * con una dirección blob:, que se libera al cambiar de archivo o al salir.
 * - Imagen: entera, sin recortar, hasta el 70 % del alto de la pantalla (se lee bien sin tapar el resto).
 * - PDF: con el visor del navegador, del mismo alto (se puede hacer zoom y pasar de página).
 * El link "Abrir en otra pestaña" lo muestra a pantalla completa si hace falta ver un detalle.
 */
const VistaCertificado = ({ archivo }) => {
  const [url, setUrl] = useState(null);

  useEffect(() => {
    if (!archivo) {
      setUrl(null);
      return undefined;
    }
    const direccion = URL.createObjectURL(archivo);
    setUrl(direccion);
    return () => URL.revokeObjectURL(direccion);
  }, [archivo]);

  if (!url) return null;
  const esPdf = archivo.type === 'application/pdf' || /\.pdf$/i.test(archivo.name);

  return (
    <div className="rounded-xl border border-slate-200 bg-white overflow-hidden flex flex-col">
      <div className="px-3 py-2 border-b border-slate-200 flex items-center justify-between gap-2 text-sm">
        <p className="font-semibold text-slate-700 flex items-center gap-1.5 min-w-0">
          <FileText className="w-4 h-4 shrink-0 text-slate-500" />
          <span className="truncate">Certificado original</span>
        </p>
        <a href={url} target="_blank" rel="noreferrer"
          className="text-xs font-semibold text-acento-600 hover:underline flex items-center gap-1 shrink-0">
          Abrir en otra pestaña <ExternalLink className="w-3.5 h-3.5" />
        </a>
      </div>
      {esPdf ? (
        <iframe src={`${url}#view=FitH`} title="Certificado original" className="w-full h-[70vh] bg-white" />
      ) : (
        // Fondo blanco también en modo oscuro: es una foto o un escaneo de papel
        <div className="bg-[#fff] flex items-center justify-center p-2">
          <img src={url} alt="Certificado original" className="max-w-full max-h-[70vh] object-contain" />
        </div>
      )}
    </div>
  );
};

export default VistaCertificado;
