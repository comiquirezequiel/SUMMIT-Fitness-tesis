package com.summit.backend.config;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * En los tests la base summit_test se arma de cero con las migraciones (db/migration) y Hibernate solo valida
 * (ddl-auto=validate en application-test.properties): si una entidad cambia y falta su migración, o la migración no
 * coincide con la entidad, la aplicación de prueba no arranca y los tests lo avisan.
 */
@Configuration
@Profile("test")
public class EsquemaDePrueba {

    @Bean
    public FlywayMigrationStrategy desdeCero() {
        return flyway -> {
            flyway.clean();
            flyway.migrate();
        };
    }
}
