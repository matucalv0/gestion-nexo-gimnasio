package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class V10UpgradeTest {
    @Test
    void upgradesV9WithoutInventingHistoricalFingerprints() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var v9 = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("9").load();
            assertEquals(9, v9.migrate().migrationsExecuted);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9001,'synthetic')");
                s.executeUpdate("INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) VALUES " +
                        "('99999999','synthetic','99999999','v10@example.invalid','2000-01-01',9001)");
                s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9001,'synthetic')");
                s.executeUpdate("INSERT INTO pago(id_mediopago,dni_empleado,estado,monto,idempotency_key) " +
                        "VALUES (9001,'99999999','PAGADO',100,'legacy-payment')");
                s.executeUpdate("INSERT INTO gasto(monto,categoria,proveedor,id_mediopago,idempotency_key) " +
                        "VALUES (10,'INSUMOS','synthetic',9001,'legacy-expense')");
            }
            var v10 = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").target("10").load();
            assertEquals(1, v10.migrate().migrationsExecuted);
            assertTrue(v10.validateWithResult().validationSuccessful);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                for (String table : java.util.List.of("pago", "gasto")) {
                    try (var r = s.executeQuery("SELECT command_fingerprint,command_actor FROM " + table)) {
                        assertTrue(r.next());
                        assertNull(r.getString(1));
                        assertNull(r.getString(2));
                    }
                }
            }
        }
    }
}
