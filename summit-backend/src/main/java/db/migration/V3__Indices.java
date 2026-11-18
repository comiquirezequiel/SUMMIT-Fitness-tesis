package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * V3: índices compuestos y por fecha (auditoría integral, P-02). Hasta acá cada tabla tenía solo los índices de sus
 * claves foráneas, de una columna: el tablero, la caja, las métricas y el control de ingreso recorrían tablas enteras
 * a medida que crecían. Los mismos índices están declarados en las entidades (@Table(indexes = ...)).
 *
 * <p>En Java para crear solo los que falten: si Hibernate (ddl-auto=update) ya creó alguno, no se repite.</p>
 */
public class V3__Indices extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();
        // Asistencia: tablero del día, límite semanal, métricas, último ingreso por socio
        indice(c, "idx_logs_fecha", "logs_asistencia", "fecha_hora");
        indice(c, "idx_logs_usuario_res_fecha", "logs_asistencia", "usuario_id, resultado, fecha_hora");
        // Cobros: turno de caja, resumen del día y del mes, pendientes de verificar, historial del socio
        indice(c, "idx_pago_estado_fecha", "pago_historial", "estado_pago, fecha_pago");
        indice(c, "idx_pago_estado_acreditacion", "pago_historial", "estado_pago, fecha_acreditacion");
        indice(c, "idx_pago_usuario_fecha", "pago_historial", "usuario_id, fecha_pago");
        indice(c, "idx_gastos_fecha", "gastos", "fecha");
        // Certificados: el que rige en cada ingreso, y los que vencen
        indice(c, "idx_cert_usuario_venc", "certificados_medicos", "usuario_id, fecha_vencimiento");
        indice(c, "idx_cert_estado_venc", "certificados_medicos", "estado_legal, fecha_vencimiento");
        // Membresía activa en cada ingreso; congelamiento vigente; cupo de una clase
        indice(c, "idx_susc_usuario_activa", "suscripciones", "usuario_id, activa, fecha_vencimiento");
        indice(c, "idx_congel_usuario_rango", "congelamientos", "usuario_id, desde, hasta");
        indice(c, "idx_reservas_horario_fecha", "reservas_clases", "horario_id, fecha_clase, estado");
    }

    private static void indice(Connection c, String nombre, String tabla, String columnas) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select 1 from information_schema.statistics "
                + "where table_schema = database() and table_name = ? and index_name = ?")) {
            ps.setString(1, tabla);
            ps.setString(2, nombre);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return;
                }
            }
        }
        try (Statement s = c.createStatement()) {
            s.execute("create index " + nombre + " on " + tabla + " (" + columnas + ")");
        }
    }
}
