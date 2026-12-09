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
 * V10: se quita el estado SUSPENDIDO de los usuarios. Ninguna pantalla lo asignaba: para que un socio no entre está la
 * baja (CANCELADO, se puede reactivar) y para el personal, desactivarlo (INACTIVO). Si alguno lo tuviera, pasa a esos
 * estados.
 *
 * <p>Está en Java porque la regla CHECK de usuarios.estado (la armó Hibernate en V1) tiene un nombre que pone MySQL: hay
 * que buscarla para cambiarla (como en V6).</p>
 */
public class V10__Sin_estado_suspendido extends BaseJavaMigration {

    private static final String ESTADOS = "'ACTIVO','INACTIVO','PENDIENTE','CANCELADO'";

    @Override
    public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();

        ejecutar(c, "update usuarios set estado = 'CANCELADO' where estado = 'SUSPENDIDO' and rol = 'SOCIO'");
        ejecutar(c, "update usuarios set estado = 'INACTIVO' where estado = 'SUSPENDIDO'");

        for (String regla : reglasSobreEstado(c)) {
            ejecutar(c, "alter table usuarios drop check `" + regla + "`");
        }
        ejecutar(c, "alter table usuarios add constraint chk_usuarios_estado check (estado in (" + ESTADOS + "))");
    }

    // Las reglas CHECK de la columna estado de usuarios (no la de rol)
    private static List<String> reglasSobreEstado(Connection c) throws SQLException {
        List<String> nombres = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("select cc.constraint_name, cc.check_clause "
                + "from information_schema.check_constraints cc join information_schema.table_constraints tc "
                + "on tc.constraint_schema = cc.constraint_schema and tc.constraint_name = cc.constraint_name "
                + "where tc.table_schema = database() and tc.table_name = 'usuarios' "
                + "and tc.constraint_type = 'CHECK'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String clausula = rs.getString(2).replace("`", "");
                if (clausula.matches("(?s).*\\bestado\\b.*")) {
                    nombres.add(rs.getString(1));
                }
            }
        }
        return nombres;
    }

    private static void ejecutar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
