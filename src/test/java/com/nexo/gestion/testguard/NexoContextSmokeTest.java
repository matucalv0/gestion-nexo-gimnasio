package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import com.nexo.gestion.security.RateLimitFilter;
import java.sql.Connection;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** Isolated end-to-end bootstrap with no listening HTTP server. */
class NexoContextSmokeTest {
    @Test
    void isolatedContextMustReleaseItsIndependentExecutor() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            try (Connection connection = ds.getConnection()) {
                sandbox.verifyMarker(connection);
                try (var statement = connection.createStatement(); var rows = statement.executeQuery("SHOW TimeZone")) {
                    assertTrue(rows.next());
                    System.out.println("N06A_POSTGRES_TIMEZONE=" + rows.getString(1));
                }
            }
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            assertEquals(13, flyway.migrate().migrationsExecuted);
            assertTrue(flyway.validateWithResult().validationSuccessful);
            System.out.println("N06A_FLYWAY_VALIDATED=V1-V12");

            var filter = new RateLimitFilter();
            filter.destroy();
            Thread worker = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.isAlive() && t.getName().equals("rate-limit-cleanup"))
                    .findFirst().orElse(null);
            if (worker != null) worker.join(TimeUnit.MILLISECONDS.toMillis(500));
            assertTrue(worker == null || !worker.isAlive(),
                    "RateLimitFilter.destroy() does not terminate its independent executor; context startup is unsafe");
            sandbox.activate();
            var rejected = new ExperimentalSpring(FullExperimentalContext.class);
            var error = assertThrows(IllegalStateException.class,
                    () -> rejected.run("--spring.datasource.url=jdbc:synthetic:forbidden"));
            assertEquals("External database configuration is prohibited", error.getMessage());
            var app = new ExperimentalSpring(FullExperimentalContext.class);
            app.setWebApplicationType(org.springframework.boot.WebApplicationType.SERVLET);
            app.setApplicationContextFactory(type -> new org.springframework.web.context.support.GenericWebApplicationContext());
            app.addInitializers(context -> {
                ((org.springframework.web.context.support.GenericWebApplicationContext) context)
                        .setServletContext(new org.springframework.mock.web.MockServletContext());
                context.getEnvironment().getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                        "nexo-experimental", java.util.Map.of(
                                "spring.jpa.hibernate.ddl-auto", "validate",
                                "spring.flyway.enabled", "false",
                                "spring.sql.init.mode", "never",
                                "spring.devtools.restart.enabled", "false")));
            });
            Thread contextWorker;
            try (var context = app.run()) {
                var actual = context.getBean(javax.sql.DataSource.class);
                assertEquals(1, context.getBeansOfType(javax.sql.DataSource.class).size());
                var factory = context.getBean(org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean.class);
                assertSame(actual, factory.getDataSource());
                try (var c = actual.getConnection()) {
                    sandbox.verifyMarker(c);
                }
                assertNotNull(context.getBean(com.nexo.gestion.services.PagoService.class));
                assertNotNull(context.getBean(com.nexo.gestion.services.SocioService.class));
                assertNotNull(context.getBean(com.nexo.gestion.repository.PagoRepository.class));
                assertTrue(context.getBeansOfType(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class).isEmpty());
                var email = context.getBean(com.nexo.gestion.services.EmailService.class);
                assertFalse(email.enviarMailHtmlDetallado("synthetic@example.invalid", "synthetic", "synthetic").exitoso());
                contextWorker = Thread.getAllStackTraces().keySet().stream()
                        .filter(t -> t.isAlive() && t.getName().equals("rate-limit-cleanup")).findFirst().orElseThrow();
                var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                        .webAppContextSetup((org.springframework.web.context.WebApplicationContext) context)
                        .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
                var users = context.getBean(com.nexo.gestion.repository.UsuarioRepository.class);
                for (var role : java.util.List.of(com.nexo.gestion.entity.Rol.ADMIN, com.nexo.gestion.entity.Rol.SOCIO)) {
                    var user = new com.nexo.gestion.entity.Usuario("smoke-" + role.name());
                    user.setPassword("synthetic");
                    user.setRol(role);
                    users.save(user);
                }
                var details = context.getBean(org.springframework.security.core.userdetails.UserDetailsService.class);
                var jwt = context.getBean(com.nexo.gestion.security.JwtService.class);
                String admin = jwt.generarToken(details.loadUserByUsername("smoke-ADMIN"));
                String socio = jwt.generarToken(details.loadUserByUsername("smoke-SOCIO"));
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/empleados"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/empleados")
                        .cookie(new jakarta.servlet.http.Cookie("jwt", admin)))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/empleados")
                        .cookie(new jakarta.servlet.http.Cookie("jwt", socio)))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
                characterize(actual, context.getBean(com.nexo.gestion.services.PagoService.class),
                        context.getBean(com.nexo.gestion.services.SocioService.class));
                verifyExpenseIdentity(actual, context.getBean(com.nexo.gestion.services.GastoService.class));
                verifyConcurrentRollback(actual, context.getBean(com.nexo.gestion.services.GastoService.class),
                        context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
                verifyPaymentRollback(actual, context.getBean(com.nexo.gestion.services.PagoService.class),
                        context.getBean(org.springframework.transaction.PlatformTransactionManager.class),
                        context.getBean(jakarta.persistence.EntityManager.class));
                if (Boolean.getBoolean("nexo.review.frontend")) {
                    FinancialFrontendReview.run(actual, mvc, admin);
                }
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/gastos")
                        .cookie(new jakarta.servlet.http.Cookie("jwt", socio))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"monto\":100,\"categoria\":\"INSUMOS\",\"proveedor\":\"synthetic\"," +
                                "\"idMedioPago\":9001,\"idempotencyKey\":\"expense-key\"}"))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
                String expenseJson = "{\"monto\":42,\"categoria\":\"INSUMOS\",\"proveedor\":\"synthetic\"," +
                        "\"idMedioPago\":9001,\"idempotencyKey\":\"stable-actor\"}";
                var create = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/gastos")
                        .cookie(new jakarta.servlet.http.Cookie("jwt", admin))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(expenseJson))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                        .andReturn().getResponse().getContentAsString();
                try (var c = actual.getConnection(); var s = c.createStatement()) {
                    assertEquals(1, s.executeUpdate("UPDATE usuario SET username='smoke-RENAMED' WHERE username='smoke-ADMIN'"));
                }
                String renamedToken = jwt.generarToken(details.loadUserByUsername("smoke-RENAMED"));
                var retried = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/gastos")
                        .cookie(new jakarta.servlet.http.Cookie("jwt", renamedToken))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(expenseJson))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                        .andReturn().getResponse().getContentAsString();
                var mapper = context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);
                assertEquals(mapper.readTree(create).get("idGasto"), mapper.readTree(retried).get("idGasto"));
            }
            contextWorker.join(TimeUnit.SECONDS.toMillis(5));
            assertFalse(contextWorker.isAlive(), "context did not stop rate limiter executor");
        }
    }

    private static void verifyPaymentRollback(javax.sql.DataSource ds,
            com.nexo.gestion.services.PagoService service,
            org.springframework.transaction.PlatformTransactionManager manager,
            jakarta.persistence.EntityManager entityManager) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) " +
                    "VALUES ('90000008','race','90000008','race@example.invalid','2000-01-01',true)");
            s.executeUpdate("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version) " +
                    "VALUES (9002,'race',10,5,true,0)");
        }
        var dto = new com.nexo.gestion.dto.PagoCreateDTO(com.nexo.gestion.entity.EstadoPago.PAGADO,
                "90000008", 9001, "99999999", java.util.List.of(
                new com.nexo.gestion.dto.DetallePagoCreateDTO(1, null, null, null, 9001),
                new com.nexo.gestion.dto.DetallePagoCreateDTO(1, null, 9002, null, null)));
        dto.setIdempotencyKey("payment-rollback-race");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var inserted = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var started = new java.util.concurrent.CountDownLatch(1);
        var pids = new java.util.concurrent.atomic.AtomicIntegerArray(2);
        try {
            var first = pool.submit(() -> {
                org.springframework.security.core.context.SecurityContextHolder.getContext()
                        .setAuthentication(testAuthentication(100L, "synthetic-operator"));
                try {
                    new org.springframework.transaction.support.TransactionTemplate(manager).execute(status -> {
                        try {
                            var c = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(ds);
                            try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
                                r.next(); pids.set(0, r.getInt(1));
                            }
                            service.crearPago(dto);
                            entityManager.flush();
                            inserted.countDown();
                            if (!release.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("release timeout");
                            status.setRollbackOnly();
                            return null;
                        } catch (Exception e) { throw new IllegalStateException(e); }
                    });
                    return "rollback";
                } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
            });
            assertTrue(inserted.await(10, TimeUnit.SECONDS));
            var second = pool.submit(() -> {
                org.springframework.security.core.context.SecurityContextHolder.getContext()
                        .setAuthentication(testAuthentication(100L, "synthetic-operator"));
                try {
                    return new org.springframework.transaction.support.TransactionTemplate(manager).execute(status -> {
                        try {
                            var c = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(ds);
                            try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
                                r.next(); pids.set(1, r.getInt(1));
                            }
                            started.countDown();
                            return service.crearPago(dto).idPago();
                        } catch (Exception e) { throw new IllegalStateException(e); }
                    });
                } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
            boolean blocked = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!blocked && System.nanoTime() < deadline) {
                try (var c = ds.getConnection(); var q = c.prepareStatement("SELECT ? = ANY(pg_blocking_pids(?))")) {
                    q.setInt(1, pids.get(0)); q.setInt(2, pids.get(1));
                    try (var r = q.executeQuery()) { blocked = r.next() && r.getBoolean(1); }
                }
                if (!blocked) Thread.yield();
            }
            assertTrue(blocked, "payment competitor must wait for winner");
            release.countDown();
            assertEquals("rollback", first.get(10, TimeUnit.SECONDS));
            assertNotNull(second.get(10, TimeUnit.SECONDS));
            try (var c = ds.getConnection(); var s = c.createStatement();
                 var r = s.executeQuery("SELECT " +
                         "(SELECT count(*) FROM pago WHERE idempotency_key='payment-rollback-race')," +
                         "(SELECT count(*) FROM detalle_pago d JOIN pago p ON p.id_pago=d.id_pago " +
                         " WHERE p.idempotency_key='payment-rollback-race')," +
                         "(SELECT stock FROM producto WHERE id_producto=9002)," +
                         "(SELECT count(*) FROM socio_membresia WHERE dni_socio='90000008')")) {
                assertTrue(r.next());
                assertEquals(1, r.getInt(1)); assertEquals(2, r.getInt(2));
                assertEquals(4, r.getInt(3)); assertEquals(1, r.getInt(4));
            }
            System.out.println("N11_PAYMENT_ROLLBACK_RACE=verified");
        } finally {
            release.countDown(); pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
    }

    private static void verifyConcurrentRollback(javax.sql.DataSource ds,
            com.nexo.gestion.services.GastoService service,
            org.springframework.transaction.PlatformTransactionManager manager) throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var inserted = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var loserStarted = new java.util.concurrent.CountDownLatch(1);
        var pids = new java.util.concurrent.atomic.AtomicIntegerArray(2);
        var dto = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("33"),
                com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "rollback-race", 9001, "rollback-race-key");
        try {
            var winner = pool.submit(() -> {
                org.springframework.security.core.context.SecurityContextHolder.getContext()
                        .setAuthentication(testAuthentication(101L, "expense-operator"));
                try {
                    new org.springframework.transaction.support.TransactionTemplate(manager).execute(status -> {
                        try {
                            var c = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(ds);
                            try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
                                r.next(); pids.set(0, r.getInt(1));
                            }
                            service.registrarGasto(dto);
                            inserted.countDown();
                            if (!release.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("release timeout");
                            status.setRollbackOnly();
                            return null;
                        } catch (Exception e) { throw new IllegalStateException(e); }
                    });
                    return "rolled-back";
                } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
            });
            assertTrue(inserted.await(10, TimeUnit.SECONDS));
            var loser = pool.submit(() -> {
                org.springframework.security.core.context.SecurityContextHolder.getContext()
                        .setAuthentication(testAuthentication(101L, "expense-operator"));
                try {
                    return new org.springframework.transaction.support.TransactionTemplate(manager).execute(status -> {
                        try {
                            var c = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(ds);
                            try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
                                r.next(); pids.set(1, r.getInt(1));
                            }
                            loserStarted.countDown();
                            return service.registrarGasto(dto).idGasto();
                        } catch (Exception e) { throw new IllegalStateException(e); }
                    });
                } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
            });
            assertTrue(loserStarted.await(10, TimeUnit.SECONDS));
            boolean blocked = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!blocked && System.nanoTime() < deadline) {
                try (var c = ds.getConnection(); var q = c.prepareStatement("SELECT ? = ANY(pg_blocking_pids(?))")) {
                    q.setInt(1, pids.get(0)); q.setInt(2, pids.get(1));
                    try (var r = q.executeQuery()) { blocked = r.next() && r.getBoolean(1); }
                }
                if (!blocked) Thread.yield();
            }
            assertTrue(blocked, "competitor must wait for the winner transaction");
            release.countDown();
            assertEquals("rolled-back", winner.get(10, TimeUnit.SECONDS));
            assertNotNull(loser.get(10, TimeUnit.SECONDS));
            try (var c = ds.getConnection(); var s = c.createStatement();
                 var r = s.executeQuery("SELECT count(*) FROM gasto WHERE idempotency_key='rollback-race-key'")) {
                assertTrue(r.next()); assertEquals(1, r.getInt(1));
            }
        } finally {
            release.countDown(); pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
    }

    private static void verifyExpenseIdentity(javax.sql.DataSource ds,
            com.nexo.gestion.services.GastoService service) throws Exception {
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        var previous = security.getAuthentication();
        security.setAuthentication(testAuthentication(101L, "expense-operator"));
        try {
            var command = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("100.00"),
                    com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", 9001, "expense-key");
            var created = service.registrarGasto(command);
            var replay = service.registrarGasto(command);
            assertEquals(created.idGasto(), replay.idGasto());
            security.setAuthentication(testAuthentication(102L, "other-operator"));
            assertEquals(403, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> service.registrarGasto(command)).getStatusCode().value());
            security.setAuthentication(testAuthentication(101L, "expense-operator"));
            var changed = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("101"),
                    com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", 9001, "expense-key");
            var conflict = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> service.registrarGasto(changed));
            assertEquals(409, conflict.getStatusCode().value());
            service.eliminarGasto(created.idGasto());
            assertFalse(service.registrarGasto(command).activo());
            var failed = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("20"),
                    com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", -1, "rollback-key");
            assertThrows(RuntimeException.class, () -> service.registrarGasto(failed));
            var recovered = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("20"),
                    com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", 9001, "rollback-key");
            assertNotNull(service.registrarGasto(recovered).idGasto());
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("INSERT INTO gasto(monto,categoria,proveedor,id_mediopago,idempotency_key,activo) " +
                        "VALUES (1,'INSUMOS','synthetic',9001,'legacy-key',true)");
            }
            var legacy = new com.nexo.gestion.dto.GastoDTO(null, java.math.BigDecimal.ONE,
                    com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", 9001, "legacy-key");
            assertEquals(409, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> service.registrarGasto(legacy)).getStatusCode().value());
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var start = new java.util.concurrent.CountDownLatch(1);
            try {
                var jobs = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
                for (int i = 0; i < 2; i++) jobs.add(pool.submit(() -> {
                    var threadContext = org.springframework.security.core.context.SecurityContextHolder.getContext();
                    threadContext.setAuthentication(testAuthentication(101L, "expense-operator"));
                    try {
                        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                        var concurrent = new com.nexo.gestion.dto.GastoDTO(null, new java.math.BigDecimal("15"),
                                com.nexo.gestion.entity.CategoriaGasto.INSUMOS, "synthetic", 9001, "expense-concurrent");
                        return service.registrarGasto(concurrent).idGasto();
                    } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
                }));
                start.countDown();
                assertEquals(jobs.get(0).get(20, TimeUnit.SECONDS), jobs.get(1).get(20, TimeUnit.SECONDS));
            } finally {
                start.countDown();
                pool.shutdownNow();
                assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
            }
            try (var c = ds.getConnection(); var s = c.createStatement();
                    var r = s.executeQuery("SELECT count(*) FROM gasto WHERE idempotency_key='expense-concurrent'")) {
                assertTrue(r.next());
                assertEquals(1, r.getInt(1));
            }
        } finally {
            security.setAuthentication(previous);
        }
    }

    private static com.nexo.gestion.dto.PagoDTO payment(com.nexo.gestion.services.PagoService service,
            String dni, String key, java.time.LocalDate start) {
        return payment(service, dni, key, start, false);
    }

    private static com.nexo.gestion.dto.PagoDTO payment(com.nexo.gestion.services.PagoService service,
            String dni, String key, java.time.LocalDate start, boolean confirmar) {
        var line = new com.nexo.gestion.dto.DetallePagoCreateDTO(1, null, null, null, 9001);
        var dto = new com.nexo.gestion.dto.PagoCreateDTO(com.nexo.gestion.entity.EstadoPago.PAGADO,
                dni, 9001, "99999999", java.util.List.of(line));
        dto.setIdempotencyKey(key);
        dto.setFechaInicioMembresia(start);
        var security = org.springframework.security.core.context.SecurityContextHolder.getContext();
        var previous = security.getAuthentication();
        security.setAuthentication(testAuthentication(100L, "synthetic-operator"));
        try {
            if (confirmar) dto.setConfirmacionImpacto(service.previsualizarCobertura(dto).token());
            return service.crearPago(dto);
        }
        finally { security.setAuthentication(previous); }
    }

    private static org.springframework.security.core.Authentication testAuthentication(long id, String name) {
        var authorities = java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"));
        var principal = new com.nexo.gestion.security.NexoUserDetails(id, name, "unused", true, authorities);
        return new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null, authorities);
    }

    private static void snapshot(javax.sql.DataSource ds, String label, String dni) throws Exception {
        try (var c = ds.getConnection(); var q = c.prepareStatement(
                "SELECT sm.fecha_inicio,sm.fecha_hasta,sm.activo,p.estado,p.monto " +
                "FROM socio_membresia sm LEFT JOIN detalle_pago d ON d.id_sm=sm.id_sm " +
                "LEFT JOIN pago p ON p.id_pago=d.id_pago WHERE sm.dni_socio=? ORDER BY sm.fecha_inicio,sm.id_sm")) {
            q.setString(1, dni);
            try (var r = q.executeQuery()) {
                while (r.next()) System.out.println("N06_CHARACTERIZATION=" + label + "|" +
                        r.getDate(1) + "|" + r.getDate(2) + "|" + r.getBoolean(3) + "|" +
                        r.getString(4) + "|" + r.getBigDecimal(5));
            }
        }
        try (var c = ds.getConnection(); var q = c.prepareStatement(
                "SELECT (SELECT count(*) FROM socio_membresia WHERE dni_socio=? AND activo " +
                        "AND fecha_inicio<=CURRENT_DATE AND fecha_hasta>=CURRENT_DATE), " +
                        "(SELECT max(fecha_hasta-CURRENT_DATE) FROM socio_membresia WHERE dni_socio=? " +
                        "AND activo AND fecha_inicio<=CURRENT_DATE AND fecha_hasta>=CURRENT_DATE), " +
                        "(SELECT coalesce(sum(monto),0) FROM pago WHERE dni_socio=? AND estado='PAGADO'), " +
                        "(SELECT coalesce(sum(monto),0) FROM pago WHERE dni_socio=? AND estado IN ('ELIMINADO','ANULADO'))")) {
            for (int i = 1; i <= 4; i++) q.setString(i, dni);
            try (var r = q.executeQuery()) {
                assertTrue(r.next());
                System.out.println("N06_CHARACTERIZATION=" + label + "_COVERAGE_TOTALS|" + r.getInt(1) +
                        "|" + r.getObject(2) + "|" + r.getBigDecimal(3) + "|" + r.getBigDecimal(4));
            }
        }
    }

    private static void characterize(javax.sql.DataSource ds, com.nexo.gestion.services.PagoService service,
            com.nexo.gestion.services.SocioService socios) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9001,'synthetic')");
            s.executeUpdate("INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) VALUES " +
                    "('99999999','synthetic','99999999','employee@example.invalid','2000-01-01',9001)");
            s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9001,'synthetic')");
            s.executeUpdate("INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo) VALUES (9001,'synthetic',30,100,true)");
            s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) VALUES " +
                    "('90000001','A','90000001','a@example.invalid','2000-01-01',true)," +
                    "('90000002','B','90000002','b@example.invalid','2000-01-01',true)," +
                    "('90000003','C','90000003','c@example.invalid','2000-01-01',true)," +
                    "('90000004','D','90000004','d@example.invalid','2000-01-01',true)," +
                    "('90000005','E','90000005','e@example.invalid','2000-01-01',true)," +
                    "('90000006','F','90000006','f@example.invalid','2000-01-01',true)," +
                    "('90000007','G','90000007','g@example.invalid','2000-01-01',true)");
            s.executeUpdate("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version) " +
                    "VALUES (9001,'synthetic H5',10,5,true,0)");
        }
        payment(service, "90000001", "a1", null);
        var duplicate = payment(service, "90000001", "a2", null);
        payment(service, "90000001", "a3", null);
        snapshot(ds, "A_BEFORE", "90000001");
        service.eliminarPago(duplicate.idPago());
        snapshot(ds, "A_AFTER", "90000001");

        var current = payment(service, "90000002", "b1", null);
        payment(service, "90000002", "b2", null);
        snapshot(ds, "B_BEFORE", "90000002");
        service.eliminarPago(current.idPago());
        payment(service, "90000002", "b3", null);
        snapshot(ds, "B_AFTER", "90000002");

        payment(service, "90000003", "c1", null);
        var requested = java.time.LocalDate.now().plusDays(5);
        System.out.println("N06_CHARACTERIZATION=C_REQUESTED|" + requested);
        var firstC = payment(service, "90000003", "c2", requested, true);
        snapshot(ds, "C_AFTER", "90000003");
        var conflict = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> payment(service, "90000003", "c2", requested.plusDays(7)));
        assertEquals(409, conflict.getStatusCode().value());
        System.out.println("N06_CHARACTERIZATION=H2_SAME_KEY_DIFFERENT_START|status=409");
        snapshot(ds, "H2_AFTER", "90000003");
        concurrentPayments(service, "90000004", "h3", "h3", "H3");
        snapshot(ds, "H3_AFTER", "90000004");
        concurrentPayments(service, "90000005", "h4a", "h4b", "H4");
        snapshot(ds, "H4_AFTER", "90000005");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(2);
        var release = new java.util.concurrent.CountDownLatch(1);
        try {
            var results = new java.util.ArrayList<java.util.concurrent.Future<String>>();
            for (int i = 0; i < 2; i++) results.add(pool.submit(() -> {
                ready.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) return "start-timeout";
                try { service.anularPago(firstC.idPago()); return "success"; }
                catch (Exception e) { return "error:" + e.getClass().getSimpleName(); }
            }));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            release.countDown();
            for (var result : results) System.out.println("N06_CHARACTERIZATION=H5_RESULT|" + result.get(20, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
        snapshot(ds, "H5_AFTER", "90000003");
        var terminalReplay = payment(service, "90000001", "a2", null);
        assertEquals(duplicate.idPago(), terminalReplay.idPago());
        assertEquals(com.nexo.gestion.entity.EstadoPago.ELIMINADO, terminalReplay.estado());
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO pago(id_mediopago,dni_empleado,estado,monto,idempotency_key) " +
                    "VALUES (9001,'99999999','PAGADO',1,'legacy-payment-key')");
        }
        var legacy = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> payment(service, "90000003", "legacy-payment-key", null));
        assertEquals(409, legacy.getStatusCode().value());
        var h6Current = payment(service, "90000006", "h6-initial", null);
        snapshot(ds, "H6_BEFORE", "90000006");
        var h6Pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        var h6Ready = new java.util.concurrent.CountDownLatch(3);
        var h6Start = new java.util.concurrent.CountDownLatch(1);
        try {
            var actions = java.util.List.<java.util.concurrent.Callable<String>>of(
                    () -> { socios.registrarAsistencia("90000006"); return "attendance:success"; },
                    () -> "renewal:" + payment(service, "90000006", "h6-renewal", null).idPago(),
                    () -> { service.anularPago(h6Current.idPago()); return "cancel:success"; });
            var results = new java.util.ArrayList<java.util.concurrent.Future<String>>();
            for (var action : actions) results.add(h6Pool.submit(() -> {
                h6Ready.countDown();
                if (!h6Start.await(10, TimeUnit.SECONDS)) return "start-timeout";
                try { return action.call(); } catch (Exception e) { return "error:" + e.getClass().getSimpleName(); }
            }));
            assertTrue(h6Ready.await(10, TimeUnit.SECONDS));
            h6Start.countDown();
            for (var result : results) System.out.println("N06_CHARACTERIZATION=H6_RESULT|" + result.get(20, TimeUnit.SECONDS));
        } finally {
            h6Start.countDown();
            h6Pool.shutdownNow();
            assertTrue(h6Pool.awaitTermination(15, TimeUnit.SECONDS));
        }
        snapshot(ds, "H6_AFTER", "90000006");
        try (var c = ds.getConnection(); var s = c.createStatement();
                var r = s.executeQuery("SELECT estado_asistencia FROM asistencia WHERE dni='90000006'")) {
            while (r.next()) System.out.println("N06_CHARACTERIZATION=H6_ATTENDANCE|" + r.getString(1));
        }
        var authContext = org.springframework.security.core.context.SecurityContextHolder.getContext();
        var priorAuth = authContext.getAuthentication();
        authContext.setAuthentication(testAuthentication(100L, "synthetic-operator"));
        com.nexo.gestion.dto.PagoDTO mixed;
        try {
            var membershipLine = new com.nexo.gestion.dto.DetallePagoCreateDTO(1, null, null, null, 9001);
            var productLine = new com.nexo.gestion.dto.DetallePagoCreateDTO(1, null, 9001, null, null);
            var dto = new com.nexo.gestion.dto.PagoCreateDTO(com.nexo.gestion.entity.EstadoPago.PAGADO,
                    "90000007", 9001, "99999999", java.util.List.of(membershipLine, productLine));
            dto.setIdempotencyKey("h5-mixed");
            mixed = service.crearPago(dto);
        } finally { authContext.setAuthentication(priorAuth); }
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) " +
                    "VALUES ('90000007',CURRENT_TIMESTAMP,'VALIDA')");
        }
        snapshot(ds, "H5_MIXED_BEFORE", "90000007");
        var mixedPool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var mixedStart = new java.util.concurrent.CountDownLatch(1);
        try {
            var results = new java.util.ArrayList<java.util.concurrent.Future<String>>();
            for (int i = 0; i < 2; i++) results.add(mixedPool.submit(() -> {
                if (!mixedStart.await(10, TimeUnit.SECONDS)) return "start-timeout";
                try { service.anularPago(mixed.idPago()); return "success"; }
                catch (Exception e) { return "error:" + e.getClass().getSimpleName(); }
            }));
            mixedStart.countDown();
            for (var result : results) System.out.println("N06_CHARACTERIZATION=H5_MIXED_RESULT|" + result.get(20, TimeUnit.SECONDS));
        } finally {
            mixedStart.countDown();
            mixedPool.shutdownNow();
            assertTrue(mixedPool.awaitTermination(15, TimeUnit.SECONDS));
        }
        snapshot(ds, "H5_MIXED_AFTER", "90000007");
        try (var c = ds.getConnection(); var s = c.createStatement();
                var r = s.executeQuery("SELECT (SELECT stock FROM producto WHERE id_producto=9001)," +
                        "(SELECT estado_asistencia FROM asistencia WHERE dni='90000007')")) {
            assertTrue(r.next());
            System.out.println("N06_CHARACTERIZATION=H5_MIXED_STOCK_ATTENDANCE|" + r.getInt(1) + "|" + r.getString(2));
        }
    }

    private static void concurrentPayments(com.nexo.gestion.services.PagoService service, String dni,
            String first, String second, String label) throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(2);
        var release = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.List<java.util.concurrent.Future<String>> futures = new java.util.ArrayList<>();
            for (String key : java.util.List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!release.await(10, TimeUnit.SECONDS)) return "start-timeout";
                    try { return "payment:" + payment(service, dni, key, null).idPago(); }
                    catch (Exception e) { return "error:" + e.getClass().getSimpleName(); }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            release.countDown();
            var outcomes = new java.util.ArrayList<String>();
            for (var f : futures) {
                String result = f.get(20, TimeUnit.SECONDS);
                outcomes.add(result);
                System.out.println("N06_CHARACTERIZATION=" + label + "_RESULT|" + result);
            }
            if (label.equals("H3")) {
                assertTrue(outcomes.get(0).startsWith("payment:"));
                assertEquals(outcomes.get(0), outcomes.get(1), "concurrent replay must return the winning payment");
            }
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
    }
}
