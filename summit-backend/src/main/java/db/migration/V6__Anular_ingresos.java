package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * V6: recepción puede anular un ingreso (por ejemplo, la cámara reconoció mal a la persona). El ingreso pasa a tener
 * resultado ANULADO, así no cuenta como día usado ni en los números del día, y queda quién lo anuló, cuándo y por qué.
 *
 * <p>Está en Java porque la regla CHECK de logs_asistencia.resultado (la armó Hibernate en V1) tiene un nombre que pone
 * MySQL: hay que buscarla para cambiarla. Las columnas se agregan solo si faltan (ddl-auto=update pudo crearlas).</p>
 */
public class V6__Anular_ingresos extends BaseJavaMigration {

    private static final String RESULTADOS = "'PERMITIDO','DENEGADO_CUENTA_INACTIVA','DENEGADO_MEMBRESIA_CONGELADA',"
            + "'DENEGADO_CUOTA_VENCIDA','DENEGADO_LIMITE_SEMANAL','DENEGADO_CERTIFICADO_MEDICO','ANULADO'";

    @Override
    public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();

        for (String regla : reglasSobreResultado(c)) {
            ejecutar(c, "alter table logs_asistencia drop check `" + regla + "`");
        }
        ejecutar(c, "alter table logs_asistencia add constraint chk_logs_asistencia_resultado "
                + "check (resultado in (" + RESULTADOS + "))");

        columna(c, "resultado_anulado", "varchar(35) check (resultado_anulado in (" + RESULTADOS + "))");
        columna(c, "anulado_por_id", "bigint");
        columna(c, "fecha_anulacion", "datetime(6)");
        columna(c, "motivo_anulacion", "varchar(200)");
        if (!existe(c, "select 1 from information_schema.key_column_usage where table_schema = database() "
                + "and table_name = 'logs_asistencia' and column_name = ? and referenced_table_name is not null",
                "anulado_por_id")) {
            ejecutar(c, "alter table logs_asistencia add constraint fk_logs_asistencia_anulado_por "
                    + "foreign key (anulado_por_id) references usuarios (id_usuario)");
        }
    }

    // Las reglas CHECK de la columna resultado (no las de resultado_anulado, si ya existiera)
    private static List<String> reglasSobreResultado(Connection c) throws SQLException {
        List<String> nombres = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("select cc.constraint_name, cc.check_clause "
                + "from information_schema.check_constraints cc join information_schema.table_constraints tc "
                + "on tc.constraint_schema = cc.constraint_schema and tc.constraint_name = cc.constraint_name "
                + "where tc.table_schema = database() and tc.table_name = 'logs_asistencia' "
                + "and tc.constraint_type = 'CHECK'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String clausula = rs.getString(2).replace("`", "");
                if (clausula.matches("(?s).*\\bresultado\\b.*") && !clausula.contains("resultado_anulado")) {
                    nombres.add(rs.getString(1));
                }
            }
        }
        return nombres;
    }

    private static void columna(Connection c, String columna, String definicion) throws SQLException {
        if (!existe(c, "select 1 from information_schema.columns where table_schema = database() "
                + "and table_name = 'logs_asistencia' and column_name = ?", columna)) {
            ejecutar(c, "alter table logs_asistencia add column " + columna + " " + definicion);
        }
    }

    private static boolean existe(Connection c, String consulta, String valor) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(consulta)) {
            ps.setString(1, valor);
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
