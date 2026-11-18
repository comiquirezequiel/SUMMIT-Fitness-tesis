import { BadgePercent, Receipt, GraduationCap } from 'lucide-react';
import { useCarga } from '../../hooks/useCarga';
import { formatMoneda, formatFecha } from '../../utils/formato';
import { TarjetaKpi } from '../graficos/base';
import { pedirMetricas, CargandoMetricas, ErrorMetricas, FilaKpis } from './comun';

/**
 * Pestaña Descuentos del tablero (solo administración): quién descontó, cuánto y con qué motivo en el período, y
 * cuántas matrículas bonificó cada uno. El tope de recepción frena un descuento grande; esto deja ver los chicos que
 * se repiten. Cuentan los cobros aprobados y sin anular.
 */
const MetricasDescuentos = ({ periodo }) => {
  const { datos, cargando, error } = useCarga(
    () => pedirMetricas(`/metricas/descuentos?desde=${periodo.desde}&hasta=${periodo.hasta}`, 'No se pudo cargar el reporte de descuentos'),
    [periodo.desde, periodo.hasta],
  );

  if (error) return <ErrorMetricas mensaje={error} />;
  if (!datos) return <CargandoMetricas />;

  return (
    <div className={`space-y-3 transition-opacity ${cargando ? 'opacity-60' : ''}`}>
      <FilaKpis columnasPc="xl:grid-cols-3">
        <TarjetaKpi titulo="Total descontado" icon={BadgePercent} valor={Number(datos.totalDescontado)} anterior={null} formato={formatMoneda} />
        <TarjetaKpi titulo="Cobros con descuento" icon={Receipt} valor={datos.cobrosConDescuento} anterior={null} />
        <TarjetaKpi titulo="Matrículas bonificadas" icon={GraduationCap} valor={datos.matriculasBonificadas} anterior={null} />
      </FilaKpis>

      <div className="bg-white border border-slate-200 rounded-xl overflow-hidden">
        <h3 className="px-3 py-2 text-sm font-semibold text-slate-800 border-b border-slate-200">Por empleado</h3>
        {datos.porEmpleado.length === 0 ? (
          <p className="p-4 text-sm text-slate-500 text-center">No hubo descuentos ni matrículas bonificadas en el período.</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm text-slate-600">
              <thead className="bg-slate-50 text-slate-500 text-xs uppercase tracking-wider border-b border-slate-200">
                <tr>
                  <th className="px-3 py-2">Empleado</th>
                  <th className="px-3 py-2 text-right">Cobros con descuento</th>
                  <th className="px-3 py-2 text-right">Total descontado</th>
                  <th className="px-3 py-2 text-right" title="Lo descontado sobre el precio de lista de esos cobros">% del precio</th>
                  <th className="px-3 py-2 text-right">Especiales</th>
                  <th className="px-3 py-2 text-right">Matrículas bonificadas</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {datos.porEmpleado.map(f => (
                  <tr key={f.empleado}>
                    <td className="px-3 py-2 font-medium text-slate-800">{f.empleado}</td>
                    <td className="px-3 py-2 text-right">{f.cobrosConDescuento}</td>
                    <td className="px-3 py-2 text-right font-semibold text-slate-800">{formatMoneda(f.totalDescontado)}</td>
                    <td className="px-3 py-2 text-right">{f.porcentajeDelPrecio != null ? `${Number(f.porcentajeDelPrecio).toLocaleString('es-AR')} %` : '—'}</td>
                    <td className="px-3 py-2 text-right">{f.descuentosEspeciales > 0 ? `${f.descuentosEspeciales} (${formatMoneda(f.totalEspeciales)})` : '—'}</td>
                    <td className="px-3 py-2 text-right">{f.matriculasBonificadas || '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {datos.especiales.length > 0 && (
        <div className="bg-white border border-slate-200 rounded-xl overflow-hidden">
          <h3 className="px-3 py-2 text-sm font-semibold text-slate-800 border-b border-slate-200">
            Descuentos especiales (con motivo escrito a mano)
            {datos.detalleRecortado && <span className="ml-2 text-xs font-normal text-slate-500">se muestran los más recientes</span>}
          </h3>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm text-slate-600">
              <thead className="bg-slate-50 text-slate-500 text-xs uppercase tracking-wider border-b border-slate-200">
                <tr>
                  <th className="px-3 py-2">Fecha</th>
                  <th className="px-3 py-2">Socio / Plan</th>
                  <th className="px-3 py-2">Motivo</th>
                  <th className="px-3 py-2">Cobró</th>
                  <th className="px-3 py-2 text-right">Descuento</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {datos.especiales.map(e => (
                  <tr key={e.idPago}>
                    <td className="px-3 py-2 whitespace-nowrap">{formatFecha(e.fecha)}</td>
                    <td className="px-3 py-2">
                      <div className="font-medium text-slate-800">{e.socio}</div>
                      <div className="text-xs text-slate-500">{e.plan}</div>
                    </td>
                    <td className="px-3 py-2">{e.motivo}</td>
                    <td className="px-3 py-2 whitespace-nowrap">{e.empleado}</td>
                    <td className="px-3 py-2 text-right whitespace-nowrap">
                      <span className="font-semibold text-slate-800">{formatMoneda(e.descuento)}</span>
                      {e.precioLista && <span className="block text-xs text-slate-500">de {formatMoneda(e.precioLista)}</span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
};

export default MetricasDescuentos;
