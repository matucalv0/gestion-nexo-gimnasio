package com.nexo.gestion.testguard;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class V11UpgradeTest {
    @Test
    void conservaFechasPreciosYCondicionesDesconocidasAlActualizarV10() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var v10 = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("10").load();
            assertEquals(10, v10.migrate().migrationsExecuted);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("""
                        INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) VALUES
                        ('90000009','synthetic','90000009','legacy@example.invalid','2000-01-01',NULL)
                        """);
                s.executeUpdate("""
                        INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo)
                        VALUES (9001,'catálogo actual',30,300,true)
                        """);
                s.executeUpdate("""
                        INSERT INTO socio_membresia(dni_socio,id_membresia,activo,fecha_inicio,fecha_hasta,precio)
                        VALUES ('90000009',9001,true,'2024-02-01','2024-03-02',150)
                        """);
            }
            var v11 = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("11").load();
            assertEquals(1, v11.migrate().migrationsExecuted);
            assertTrue(v11.validateWithResult().validationSuccessful);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                long identidad;
                try (var r = s.executeQuery("SELECT identidad_cobertura,activo FROM socio")) {
                    assertTrue(r.next());
                    identidad = r.getLong(1);
                    assertTrue(identidad > 0);
                    assertNull(r.getObject(2));
                }
                s.executeUpdate("UPDATE socio SET dni='90000019' WHERE dni='90000009'");
                try (var r = s.executeQuery("""
                        SELECT identidad_cobertura,fecha_inicio::text,fecha_hasta::text,precio::text,
                               inicio_contratado,fin_contratado,duracion_contratada,nombre_plan_contratado,
                               tipo_contratado,cupo_semanal_contratado,modalidad_inicio
                        FROM socio JOIN socio_membresia ON dni=dni_socio WHERE dni='90000019'
                        """)) {
                    assertTrue(r.next());
                    assertEquals(identidad, r.getLong(1));
                    assertEquals("2024-02-01", r.getString(2));
                    assertEquals("2024-03-02", r.getString(3));
                    assertEquals("150.00", r.getString(4));
                    for (int i = 5; i <= 11; i++) assertNull(r.getObject(i));
                }
            }
        }
    }
}
