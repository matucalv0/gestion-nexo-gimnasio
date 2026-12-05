package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class PersistenceInfrastructureTest {
    @Test
    void migrationsConstraintsAndIndependentTransactions() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            DataSource dataSource = sandbox.dataSource();
            try (Connection c = dataSource.getConnection()) {
                sandbox.verifyMarker(c);
            }
            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("classpath:db/migration")
                    // The guard marker deliberately makes the fresh schema non-empty.
                    // Baseline zero does not skip V1.
                    .baselineOnMigrate(true).baselineVersion("0")
                    .target("9")
                    .load();
            var migration = flyway.migrate();
            assertEquals(9, migration.migrationsExecuted);
            assertTrue(flyway.validateWithResult().validationSuccessful);
            try (Connection c = dataSource.getConnection()) {
                sandbox.verifyMarker(c);
                try (Statement s = c.createStatement();
                        ResultSet rows = s.executeQuery("SELECT version, checksum, success FROM flyway_schema_history WHERE type = 'SQL' ORDER BY installed_rank")) {
                    int n = 0;
                    while (rows.next()) {
                        n++;
                        assertEquals(Integer.toString(n), rows.getString(1));
                        assertNotNull(rows.getObject(2));
                        assertTrue(rows.getBoolean(3));
                        System.out.println("NEXO_FLYWAY_V" + n + "_CHECKSUM=" + rows.getInt(2));
                    }
                    assertEquals(9, n);
                }
                try (var input = Flyway.class.getResourceAsStream(
                        "/META-INF/maven/org.flywaydb/flyway-core/pom.properties")) {
                    assertNotNull(input);
                    var properties = new java.util.Properties();
                    properties.load(input);
                    System.out.println("NEXO_FLYWAY_VERSION=" + properties.getProperty("version"));
                }
                System.out.println("NEXO_TX_ISOLATION=" + c.getTransactionIsolation());
                verifyCatalog(c);
                verifyConstraints(c);
            }
            verifyTransactions(dataSource);
        }
    }

    private static void verifyCatalog(Connection c) throws SQLException {
        var expectedConstraints = new java.util.HashSet<>(java.util.List.of(
                "uq_socio_email", "uq_socio_telefono", "uq_empleado_email", "uq_empleado_telefono",
                "chk_producto_stock_no_negativo", "ck_producto_o_membresia", "fk_pago_empleado"));
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(
                "SELECT conname FROM pg_constraint WHERE connamespace='public'::regnamespace AND convalidated")) {
            while (rows.next()) expectedConstraints.remove(rows.getString(1));
        }
        assertTrue(expectedConstraints.isEmpty(), "Missing constraints: " + expectedConstraints);
        var expectedIndexes = new java.util.HashSet<>(java.util.List.of(
                "uq_asistencia_dni_fecha", "idx_pago_idempotency_key", "idx_gasto_idempotency_key"));
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(
                "SELECT c.relname FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid " +
                        "JOIN pg_namespace n ON n.oid=c.relnamespace " +
                        "WHERE n.nspname='public' AND i.indisunique AND i.indisvalid")) {
            while (rows.next()) expectedIndexes.remove(rows.getString(1));
        }
        assertTrue(expectedIndexes.isEmpty(), "Missing unique indexes: " + expectedIndexes);
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(
                "SELECT c.relname, pg_get_expr(i.indpred,i.indrelid) FROM pg_index i " +
                        "JOIN pg_class c ON c.oid=i.indexrelid " +
                        "WHERE c.relname IN ('idx_pago_idempotency_key','idx_gasto_idempotency_key')")) {
            int checked = 0;
            while (rows.next()) {
                assertEquals("(idempotency_key IS NOT NULL)", rows.getString(2));
                checked++;
            }
            assertEquals(2, checked);
        }
        System.out.println("NEXO_CATALOG_CONSTRAINTS_AND_INDEXES=verified");
    }

    private static void verifyConstraints(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9001,'Synthetic')");
            s.executeUpdate("INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) " +
                    "VALUES ('t-employee','Synthetic','t-phone','t-employee@example.invalid','2000-01-01',9001)");
            s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento) " +
                    "VALUES ('t-member','Synthetic','s-phone','t-member@example.invalid','2000-01-01')");
            s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9001,'Synthetic')");
            s.executeUpdate("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version) " +
                    "VALUES (9001,'Synthetic',1,1,true,0)");
            rejected(s, "INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento) " +
                    "VALUES ('t-other','Synthetic','s-phone','other@example.invalid','2000-01-01')", "23505", "socio", "uq_socio_telefono");
            rejected(s, "INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento) " +
                    "VALUES ('t-other','Synthetic','other-phone','t-member@example.invalid','2000-01-01')", "23505", "socio", "uq_socio_email");
            rejected(s, "INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) " +
                    "VALUES ('t-other','Synthetic','other-phone','t-employee@example.invalid','2000-01-01',9001)", "23505", "empleado", "uq_empleado_email");
            rejected(s, "INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) " +
                    "VALUES ('t-other','Synthetic','t-phone','other@example.invalid','2000-01-01',9001)", "23505", "empleado", "uq_empleado_telefono");
            rejected(s, "UPDATE producto SET stock=-1 WHERE id_producto=9001", "23514", "producto", "chk_producto_stock_no_negativo");
            rejected(s, "INSERT INTO pago(id_mediopago,dni_empleado,estado,monto) " +
                    "VALUES (9001,'missing','PAGADO',1)", "23503", "pago", "fk_pago_empleado");
            s.executeUpdate("INSERT INTO pago(id_pago,id_mediopago,dni_empleado,estado,monto,idempotency_key) " +
                    "VALUES (9001,9001,'t-employee','PAGADO',1,'synthetic-payment')");
            rejected(s, "INSERT INTO pago(id_mediopago,dni_empleado,estado,monto,idempotency_key) " +
                    "VALUES (9001,'t-employee','PAGADO',1,'synthetic-payment')", "23505", "pago", "idx_pago_idempotency_key");
            s.executeUpdate("INSERT INTO pago(id_mediopago,dni_empleado,estado,monto,idempotency_key) " +
                    "VALUES (9001,'t-employee','PAGADO',1,NULL),(9001,'t-employee','PAGADO',1,NULL)");
            s.executeUpdate("INSERT INTO gasto(monto,categoria,proveedor,id_mediopago,idempotency_key) " +
                    "VALUES (1,'INSUMOS','Synthetic',9001,'synthetic-expense')");
            rejected(s, "INSERT INTO gasto(monto,categoria,proveedor,id_mediopago,idempotency_key) " +
                    "VALUES (1,'INSUMOS','Synthetic',9001,'synthetic-expense')", "23505", "gasto", "idx_gasto_idempotency_key");
            s.executeUpdate("INSERT INTO gasto(monto,categoria,proveedor,id_mediopago,idempotency_key) " +
                    "VALUES (1,'INSUMOS','Synthetic',9001,NULL),(1,'INSUMOS','Synthetic',9001,NULL)");
            s.executeUpdate("INSERT INTO detalle_pago(id_pago,numero,id_producto,cantidad,precio_unitario) " +
                    "VALUES (9001,1,9001,1,1)");
            rejected(s, "INSERT INTO detalle_pago(id_pago,numero,cantidad,precio_unitario) " +
                    "VALUES (9001,2,1,1)", "23514", "detalle_pago", "ck_producto_o_membresia");
            s.executeUpdate("INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido) " +
                    "VALUES (9001,'Synthetic',30,1)");
            s.executeUpdate("INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,precio,activo) " +
                    "VALUES (9001,'t-member',9001,CURRENT_DATE,1,true)");
            rejected(s, "INSERT INTO detalle_pago(id_pago,numero,id_producto,id_sm,cantidad,precio_unitario) " +
                    "VALUES (9001,3,9001,9001,1,1)", "23514", "detalle_pago", "ck_producto_o_membresia");
            s.executeUpdate("INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) " +
                    "VALUES (9001,4,9001,1,1)");
            s.executeUpdate("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('t-member',TIMESTAMPTZ '2026-06-01 15:00:00+00','VALIDA')");
            rejected(s, "INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('t-member',TIMESTAMPTZ '2026-06-01 16:00:00+00','VALIDA')", "23505", "asistencia", "uq_asistencia_dni_fecha");
            s.executeUpdate("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('t-member',TIMESTAMPTZ '2026-06-02 15:00:00+00','VALIDA')");
            s.executeUpdate("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('t-member',TIMESTAMPTZ '2026-05-31 23:00:00+00','VALIDA')");
            rejected(s, "INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('t-member',TIMESTAMPTZ '2026-06-01 02:00:00+00','VALIDA')", "23505", "asistencia", "uq_asistencia_dni_fecha");
            s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento) " +
                    "VALUES ('t-member-2','Synthetic','s-phone-2','t-member-2@example.invalid','2000-01-01')");
            s.executeUpdate("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) VALUES " +
                    "('t-member-2',TIMESTAMPTZ '2026-06-01 02:59:59+00','VALIDA')," +
                    "('t-member-2',TIMESTAMPTZ '2026-06-01 03:00:00+00','VALIDA')");
        }
        System.out.println("NEXO_CONSTRAINT_CASES=FK,UNIQUE_MEMBER_EMPLOYEE,STOCK,XOR,ATTENDANCE,PAYMENT_KEY,EXPENSE_KEY,NULL_KEYS");
    }

    private static void rejected(Statement statement, String sql, String expectedState,
            String table, String constraint) {
        var error = assertThrows(org.postgresql.util.PSQLException.class, () -> statement.executeUpdate(sql));
        assertEquals(expectedState, error.getSQLState());
        assertNotNull(error.getServerErrorMessage());
        assertEquals(table, error.getServerErrorMessage().getTable());
        assertEquals(constraint, error.getServerErrorMessage().getConstraint());
    }

    private static void verifyTransactions(DataSource ds) throws Exception {
        try (Connection setup = ds.getConnection(); Statement s = setup.createStatement()) {
            s.execute("CREATE TABLE nexo_tx_probe (id integer PRIMARY KEY, description text NOT NULL)");
        }
        try (Connection first = ds.getConnection(); Connection second = ds.getConnection()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            assertReadCommitted(first);
            assertReadCommitted(second);
            int pid1 = pid(first);
            int pid2 = pid(second);
            assertNotEquals(pid1, pid2);
            System.out.println("NEXO_TX_PIDS_DISTINCT=true");
            try (Statement a = first.createStatement(); Statement b = second.createStatement()) {
                a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (1,'committed')");
                assertEquals(0, count(b, 1));
                first.commit();
                assertEquals(1, count(b, 1));
                a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (2,'rollback')");
                first.rollback();
                assertEquals(0, count(b, 2));
                second.rollback();
                a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (3,'lock')");
                var started = new CountDownLatch(1);
                var pool = Executors.newSingleThreadExecutor();
                try {
                    var waiting = pool.submit(() -> {
                        started.countDown();
                        try {
                            b.executeUpdate("INSERT INTO nexo_tx_probe VALUES (3,'conflict')");
                            return "unexpected-success";
                        } catch (SQLException e) {
                            return e.getSQLState();
                        }
                    });
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    awaitBlocked(ds, pid1, pid2);
                    first.commit();
                    assertEquals("23505", waiting.get(10, TimeUnit.SECONDS));
                    second.rollback();
                    System.out.println("NEXO_BLOCKING_AND_UNIQUE_CONFLICT=verified");
                    a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (4,'rollback releases')");
                    var waitingAfterRollback = pool.submit(() -> b.executeUpdate(
                            "INSERT INTO nexo_tx_probe VALUES (4,'second commits')"));
                    awaitBlocked(ds, pid1, pid2);
                    first.rollback();
                    assertEquals(1, waitingAfterRollback.get(10, TimeUnit.SECONDS));
                    second.commit();
                    assertEquals(1, count(a, 4));
                    first.rollback();
                    System.out.println("NEXO_BLOCK_RELEASE_AFTER_ROLLBACK=verified");
                    a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (5,'timeout')");
                    b.execute("SET LOCAL lock_timeout = '250ms'");
                    var timeout = pool.submit(() -> {
                        try {
                            b.executeUpdate("INSERT INTO nexo_tx_probe VALUES (5,'timeout')");
                            return "unexpected-success";
                        } catch (SQLException e) {
                            return e.getSQLState();
                        }
                    });
                    assertEquals("55P03", timeout.get(10, TimeUnit.SECONDS));
                    second.rollback();
                    first.rollback();
                    System.out.println("NEXO_LOCK_TIMEOUT=verified");
                    a.executeUpdate("INSERT INTO nexo_tx_probe VALUES (6,'observer failure')");
                    b.execute("SET LOCAL statement_timeout = '20s'");
                    b.execute("SET LOCAL lock_timeout = '15s'");
                    var observerFailureWorker = pool.submit(() -> {
                        try {
                            b.executeUpdate("INSERT INTO nexo_tx_probe VALUES (6,'worker')");
                            return (SQLException) null;
                        } catch (SQLException e) {
                            return e;
                        }
                    });
                    try {
                        awaitBlocked(ds, pid1, pid2);
                        DataSource failingObserver = new org.springframework.jdbc.datasource.AbstractDataSource() {
                            @Override public Connection getConnection() throws SQLException {
                                throw new SQLException("synthetic observer failure");
                            }
                            @Override public Connection getConnection(String u, String p) throws SQLException {
                                throw new SQLException("synthetic observer failure");
                            }
                        };
                        var error = assertThrows(SQLException.class,
                                () -> awaitBlocked(failingObserver, pid1, pid2));
                        assertEquals("synthetic observer failure", error.getMessage());
                    } finally {
                        try {
                            b.cancel();
                            SQLException cancelled = observerFailureWorker.get(4, TimeUnit.SECONDS);
                            assertNotNull(cancelled, "worker unexpectedly succeeded");
                            assertEquals("57014", cancelled.getSQLState());
                            assertTrue(cancelled.getMessage().contains("canceling statement due to user request"),
                                    cancelled.getMessage());
                            assertEquals(1, count(a, 6), "blocker must retain its uncommitted row");
                        } finally {
                            first.rollback();
                            second.rollback();
                        }
                    }
                    System.out.println("NEXO_OBSERVER_FAILURE_CLEANUP=verified");
                } finally {
                    pool.shutdownNow();
                    try { b.cancel(); } catch (SQLException ignored) { }
                    try { first.rollback(); } finally {
                        assertTrue(pool.awaitTermination(12, TimeUnit.SECONDS), "worker did not terminate");
                    }
                }
            }
        }
    }

    private static void assertReadCommitted(Connection connection) throws SQLException {
        assertEquals(Connection.TRANSACTION_READ_COMMITTED, connection.getTransactionIsolation());
        try (Statement s = connection.createStatement(); ResultSet rows = s.executeQuery("SHOW transaction_isolation")) {
            assertTrue(rows.next());
            assertEquals("read committed", rows.getString(1));
        }
    }

    private static void awaitBlocked(DataSource ds, int blocker, int blockedPid) throws SQLException {
        try (Connection observer = ds.getConnection()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                try (var query = observer.prepareStatement("SELECT ? = ANY(pg_blocking_pids(?))")) {
                    query.setInt(1, blocker);
                    query.setInt(2, blockedPid);
                    try (ResultSet rows = query.executeQuery()) {
                        if (rows.next() && rows.getBoolean(1)) return;
                    }
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            fail("second transaction never observed blocked by first");
        }
    }

    private static int pid(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT pg_backend_pid()")) {
            assertTrue(r.next());
            return r.getInt(1);
        }
    }

    private static int count(Statement s, int id) throws SQLException {
        try (ResultSet r = s.executeQuery("SELECT count(*) FROM nexo_tx_probe WHERE id=" + id)) {
            assertTrue(r.next());
            return r.getInt(1);
        }
    }
}
