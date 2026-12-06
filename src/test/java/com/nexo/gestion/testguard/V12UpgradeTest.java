package com.nexo.gestion.testguard;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class V12UpgradeTest {
    @Test
    void conservaAsistenciaV11ValidaSinInferirAtribucionYProtegeElVinculo() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            assertEquals(11, Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("11").load().migrate().migrationsExecuted);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("""
                        INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento) VALUES
                        ('92000001','synthetic','92000001','one12@example.invalid','2000-01-01'),
                        ('92000002','synthetic','92000002','two12@example.invalid','2000-01-01')
                        """);
                s.executeUpdate("""
                        INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo)
                        VALUES (9201,'synthetic',7,30,true)
                        """);
                s.executeUpdate("""
                        INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                        VALUES (9201,'92000001',9201,'2024-02-26','2024-03-03',30,true)
                        """);
                s.executeUpdate("""
                        INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) VALUES
                        ('92000001','2024-02-29 15:00:00+00','VALIDA'),
                        ('92000002','2024-02-29 15:00:00+00','VALIDA')
                        """);
            }
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("12").load();
            assertEquals(1, flyway.migrate().migrationsExecuted);
            assertTrue(flyway.validateWithResult().validationSuccessful);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                try (var r = s.executeQuery("""
                        SELECT count(*) FROM asistencia
                        WHERE id_sm IS NULL AND estado_asistencia='VALIDA' AND fecha_hora='2024-02-29 15:00:00+00'
                        """)) {
                    assertTrue(r.next());
                    assertEquals(2, r.getInt(1));
                }
                assertEquals("23503", assertThrows(SQLException.class, () ->
                        s.executeUpdate("UPDATE asistencia SET id_sm=9201 WHERE dni='92000002'")).getSQLState());
                assertEquals(1, s.executeUpdate("UPDATE asistencia SET id_sm=9201 WHERE dni='92000001'"));
                assertEquals("23514", assertThrows(SQLException.class, () ->
                        s.executeUpdate("UPDATE asistencia SET estado_asistencia='PENDIENTE' WHERE dni='92000001'")).getSQLState());
                assertEquals(1, s.executeUpdate("UPDATE socio SET dni='92000003' WHERE dni='92000001'"));
            }
            try (var c = ds.getConnection(); var s = c.createStatement();
                 var r = s.executeQuery("SELECT dni,id_sm FROM asistencia WHERE id_sm=9201")) {
                assertTrue(r.next());
                assertEquals("92000003", r.getString(1));
                assertEquals(9201, r.getInt(2));
            }
        }
    }
}
