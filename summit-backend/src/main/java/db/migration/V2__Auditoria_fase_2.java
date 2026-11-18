package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * V2: auditoría integral, fase 2.
 * <ul>
 *   <li>Cobros: fecha de acreditación (la que mira la caja) y anulación de un cobro aprobado.</li>
 *   <li>Caja: la fila que se bloquea para que cierres, cobros y gastos pasen de a uno.</li>
 *   <li>Certificados: lo que el certificado dice sobre la aptitud (APTO / NO APTO).</li>
 *   <li>Rutinas: rastro de un ejercicio contraindicado que se agregó igual.</li>
 * </ul>
 *
 * <p>Está en Java y no en SQL porque tiene que poder correr sobre una base donde Hibernate (ddl-auto=update) ya creó
 * parte de esto: cada paso se hace solo si falta (MySQL no tiene ADD COLUMN IF NOT EXISTS). Las migraciones que
 * siguen pueden ir en SQL común (V3__algo.sql en resources/db/migration).</p>
 */
public class V2__Auditoria_fase_2 extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();

        columna(c, "pago_historial", "fecha_acreditacion", "datetime(6)");
        columna(c, "pago_historial", "anulado", "bit not null default 0");
        columna(c, "pago_historial", "anulado_por_id", "bigint");
        columna(c, "pago_historial", "fecha_anulacion", "datetime(6)");
        columna(c, "pago_historial", "motivo_anulacion", "varchar(200)");
        claveForanea(c, "pago_historial", "anulado_por_id", "FK82wqbacoavflu6ug6vaeucveo");
        // Los cobros que ya estaban aprobados se dan por acreditados cuando se cargaron: los cierres hechos no cambian
        ejecutar(c, "update pago_historial set fecha_acreditacion = fecha_pago "
                + "where estado_pago = 'APROBADO' and fecha_acreditacion is null");

        ejecutar(c, "create table if not exists caja_candado (id_candado bigint not null, primary key (id_candado)) engine=InnoDB");
        ejecutar(c, "insert ignore into caja_candado (id_candado) values (1)");

        columna(c, "certificados_medicos", "apto_declarado", "bit");

        columna(c, "rutina_ejercicios", "forzado_por_id", "bigint");
        columna(c, "rutina_ejercicios", "fecha_forzado", "datetime(6)");
        columna(c, "rutina_ejercicios", "riesgos_al_forzar", "varchar(500)");
        claveForanea(c, "rutina_ejercicios", "forzado_por_id", "FK3hsoacffy7fevkjbrbch4qc62");
    }

    private static void columna(Connection c, String tabla, String columna, String definicion) throws SQLException {
        if (!existe(c, "select 1 from information_schema.columns where table_schema = database() "
                + "and table_name = ? and column_name = ?", tabla, columna)) {
            ejecutar(c, "alter table " + tabla + " add column " + columna + " " + definicion);
        }
    }

    // Hacia usuarios(id_usuario); si la columna ya tiene una clave foránea (la creó Hibernate), no se agrega otra
    private static void claveForanea(Connection c, String tabla, String columna, String nombre) throws SQLException {
        if (!existe(c, "select 1 from information_schema.key_column_usage where table_schema = database() "
                + "and table_name = ? and column_name = ? and referenced_table_name is not null", tabla, columna)) {
            ejecutar(c, "alter table " + tabla + " add constraint " + nombre + " foreign key (" + columna
                    + ") references usuarios (id_usuario)");
        }
    }

    private static boolean existe(Connection c, String consulta, String tabla, String columna) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(consulta)) {
            ps.setString(1, tabla);
            ps.setString(2, columna);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static void ejecutar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
