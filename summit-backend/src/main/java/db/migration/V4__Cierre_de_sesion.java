package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.ResultSet;
import java.sql.Statement;

/**
 * V4: usuarios.sesiones_desde, el momento del último cierre de sesión. Los tokens emitidos antes dejan de servir
 * (auditoría integral, S-05). Solo se agrega si falta (Hibernate con ddl-auto=update pudo haberla creado).
 */
public class V4__Cierre_de_sesion extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            boolean existe;
            try (ResultSet rs = s.executeQuery("select 1 from information_schema.columns where table_schema = database() "
                    + "and table_name = 'usuarios' and column_name = 'sesiones_desde'")) {
                existe = rs.next();
            }
            if (!existe) {
                s.execute("alter table usuarios add column sesiones_desde datetime(6)");
            }
        }
    }
}
