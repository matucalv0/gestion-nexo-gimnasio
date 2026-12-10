package com.nexo.gestion.testguard;

import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.dto.ModalidadInicio;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.entity.EstadoPago;
import com.nexo.gestion.exceptions.ConfirmacionCoberturaException;
import com.nexo.gestion.services.PagoService;
import com.nexo.gestion.services.SocioService;
import com.nexo.gestion.services.DashboardService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import static org.junit.jupiter.api.Assertions.*;

class PagoDuracionPostgresTest {
    @Test
    void renovacionesYContratosEnPostgresProtegido() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            assertEquals(14, flyway.migrate().migrationsExecuted);
            assertTrue(flyway.validateWithResult().validationSuccessful);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9001,'synthetic')");
                s.executeUpdate("INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto) VALUES "
                        + "('99999999','synthetic','99999999','employee@example.invalid','2000-01-01',9001)");
                s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9001,'synthetic')");
                s.executeUpdate("INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo) VALUES (9001,'synthetic',1,100,true)");
                s.executeUpdate("""
                        INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
                        VALUES (9002,'Plan experimental',30,200,true,'FUNCIONAL',2)
                        """);
                s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) VALUES "
                        + "('90000001','synthetic','90000001','member@example.invalid','2000-01-01',true)");
                for (int i = 2; i <= 8; i++) {
                    s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)"
                            + " VALUES ('9000000" + i + "','synthetic','9000000" + i + "','member" + i
                            + "@example.invalid','2000-01-01',NULL)");
                }
            }
            LocalDate inicio = LocalDate.of(2028, 2, 29);
            try (var context = contextoProtegido(sandbox)) {
                var solicitud = new PagoCreateDTO(EstadoPago.PAGADO, "90000001", 9001, "99999999",
                        List.of(new DetallePagoCreateDTO(1, null, null, null, 9001)));
                solicitud.setFechaInicioMembresia(inicio);
                var pagos = context.getBean(PagoService.class);
                var socios = context.getBean(SocioService.class);
                pagos.crearPago(solicitud);
                try (var c = ds.getConnection();
                     var q = c.prepareStatement("SELECT fecha_inicio, fecha_hasta FROM socio_membresia WHERE dni_socio=?")) {
                    q.setString(1, "90000001");
                    try (var rows = q.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(inicio, rows.getObject(1, LocalDate.class));
                        assertEquals(inicio, rows.getObject(2, LocalDate.class));
                    }
                }
                var hoy = CoberturaTemporal.hoy();
                incidenteB(ds, pagos, socios, hoy);
                incidenteC(ds, pagos, socios, hoy);
                brechasYVencidos(ds, pagos, socios, context.getBean(DashboardService.class), hoy);
                conservacionYProteccion(ds, pagos, socios, hoy);
                var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
                concurrencia(context.getBean(DataSource.class), pagos, tx, hoy);
                rollback(ds, pagos, tx, hoy);
                replayV1(ds, pagos);
                probarContratoHttp(context, hoy);
            }
        }
    }

    static GenericWebApplicationContext contextoProtegido(PostgresSandbox sandbox) {
        return contextoProtegido(sandbox, true);
    }

    static GenericWebApplicationContext contextoProtegido(PostgresSandbox sandbox, Boolean habilitado) {
        if (PostgresSandbox.current() != sandbox) sandbox.activate();
        var app = new ExperimentalSpring(FullExperimentalContext.class);
        app.setWebApplicationType(WebApplicationType.SERVLET);
        app.setApplicationContextFactory(type -> new GenericWebApplicationContext());
        app.addInitializers(context -> {
            ((GenericWebApplicationContext) context).setServletContext(new MockServletContext());
            var propiedades = new java.util.HashMap<String, Object>(Map.of("spring.jpa.hibernate.ddl-auto", "validate", "spring.flyway.enabled", "false",
                            "spring.sql.init.mode", "never", "spring.devtools.restart.enabled", "false",
                            "spring.jpa.show-sql", "false"));
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("nexo-experimental", propiedades));
            if (habilitado != null) context.getEnvironment().getPropertySources().addFirst(
                    new org.springframework.core.env.SystemEnvironmentPropertySource("nexo-feature-env",
                            Map.of("NEXO_COBERTURA_RETROACTIVA_COBRO_ACTUAL", habilitado.toString())));
        });
        return (GenericWebApplicationContext) app.run();
    }

    private void incidenteB(DataSource ds, PagoService pagos, SocioService socios, LocalDate hoy) throws Exception {
        String dni = "90000002";
        // Un contrato futuro heredado, con precio y fechas comprobables, pero sin snapshot original.
        insertarPeriodo(ds, dni, hoy.plusDays(5), hoy.plusDays(12));
        var previo = socios.buscarSocioPorDni(dni);
        assertEquals(0, previo.diasRestantes());
        assertEquals(0, previo.diasCoberturaContinua());
        var futuro = previo.contratacionesFuturas().get(0);
        var solicitud = comando(dni, 9002, null, null);
        var previa = assertThrows(ConfirmacionCoberturaException.class, () -> pagos.crearPago(solicitud)).impacto();
        assertEquals(hoy, previa.inicio());
        assertEquals(hoy.plusDays(29), previa.fin());
        assertEquals(futuro.idSm(), previa.cambios().get(0).idContrato());
        solicitud.setConfirmacionImpacto(previa.token());
        pagos.crearPago(solicitud);
        var despues = socios.buscarSocioPorDni(dni);
        assertEquals(30, despues.diasRestantes());
        assertEquals(38, despues.diasCoberturaContinua());
        assertEquals(hoy.plusDays(37), despues.finCoberturaContinua());
        assertEquals(hoy.plusDays(30), despues.contratacionesFuturas().get(0).fechaInicio());
        assertNull(despues.contratacionesFuturas().get(0).duracionContratada());
        assertEquals(1, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='" + dni + "'"));
        assertEquals(1, cantidad(ds, "SELECT count(*) FROM cambio_cobertura WHERE id_sm=" + futuro.idSm()));
    }

    private void incidenteC(DataSource ds, PagoService pagos, SocioService socios, LocalDate hoy) throws Exception {
        String dni = "90000003";
        pagos.crearPago(comando(dni, 9002, ModalidadInicio.HOY, null));
        pagos.crearPago(comando(dni, 9002, ModalidadInicio.CONTINUAR, null));
        var solicitud = comando(dni, 9002, ModalidadInicio.PERSONALIZADA, hoy.plusDays(5));
        var anterior = pagos.previsualizarCobertura(solicitud);
        assertEquals(2, anterior.cambios().size());
        pagos.crearPago(comando(dni, 9002, null, null));
        solicitud.setConfirmacionImpacto(anterior.token());
        var conflicto = assertThrows(ConfirmacionCoberturaException.class, () -> pagos.crearPago(solicitud));
        var vigente = conflicto.impacto();
        assertNotEquals(anterior.token(), vigente.token());
        assertEquals(3, vigente.cambios().size());
        assertEquals(25, vigente.cambios().get(0).diasPerdidos());
        assertEquals(3, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='" + dni + "'"));
        assertEquals(0, cantidad(ds, "SELECT count(*) FROM cambio_cobertura c JOIN socio_membresia sm USING(id_sm) WHERE sm.dni_socio='" + dni + "'"));
        solicitud.setConfirmacionImpacto(vigente.token());
        solicitud.setIdempotencyKey("n12-personalizada");
        autenticar();
        try {
            var pago = pagos.crearPago(solicitud);
            assertEquals(pago.idPago(), pagos.crearPago(solicitud).idPago());
            solicitud.setConfirmacionImpacto(anterior.token());
            assertEquals(409, assertThrows(ResponseStatusException.class, () -> pagos.crearPago(solicitud))
                    .getStatusCode().value());
            assertThrows(ConfirmacionCoberturaException.class, () -> pagos.anularPago(pago.idPago()));
        } finally {
            SecurityContextHolder.clearContext();
        }
        var contratos = socios.buscarMembresiasPorSocio(dni);
        assertEquals(List.of(hoy, hoy.plusDays(5), hoy.plusDays(35), hoy.plusDays(65)),
                contratos.stream().map(c -> c.fechaInicio()).toList());
        assertEquals(hoy.plusDays(4), contratos.get(0).fechaHasta());
        assertEquals(hoy.plusDays(29), contratos.get(0).finContratado());
        assertEquals(hoy.plusDays(30), contratos.get(2).inicioContratado());
        assertEquals(hoy.plusDays(64), contratos.get(2).fechaHasta());
        assertEquals(hoy.plusDays(94), contratos.get(3).fechaHasta());
        assertEquals(95, socios.buscarSocioPorDni(dni).diasCoberturaContinua());
        assertEquals(4, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='" + dni + "' AND estado='PAGADO'"));
        assertEquals(3, cantidad(ds, "SELECT count(*) FROM cambio_cobertura c JOIN socio_membresia sm USING(id_sm) WHERE sm.dni_socio='" + dni + "'"));
    }

    private void brechasYVencidos(DataSource ds, PagoService pagos, SocioService socios, DashboardService dashboard,
                                 LocalDate hoy) throws Exception {
        insertarPeriodo(ds, "90000004", hoy.minusDays(4), hoy.minusDays(1));
        pagos.crearPago(comando("90000004", 9001, null, null));
        insertarPeriodo(ds, "90000004", hoy.plusDays(2), hoy.plusDays(9));
        var socio = socios.buscarSocioPorDni("90000004");
        assertEquals(1, socio.diasRestantes());
        assertEquals(1, socio.diasCoberturaContinua());
        assertEquals(hoy, socio.finCoberturaContinua());
        assertEquals(hoy.plusDays(2), socio.contratacionesFuturas().get(0).fechaInicio());
        assertEquals(1, socios.membresiaVigenteSocio("90000004").diasRestantes());
        var listado = socios.buscarSociosExtendidos(0, 10, "90000004", "ACTIVOS").content();
        assertEquals(1, listado.size());
        assertEquals(1, listado.get(0).diasRestantes());
        assertEquals(1, listado.get(0).diasCoberturaContinua());
        assertEquals(hoy.plusDays(2), listado.get(0).contratacionesFuturas().get(0).fechaInicio());
        assertEquals(hoy, socios.obtenerUltimoVencimiento("90000004").finCoberturaContinua());
        var porVencer = dashboard.obtenerDashboard().listaPorVencer();
        assertEquals(1, porVencer.stream().filter(p -> p.dni().equals("90000004"))
                .findFirst().orElseThrow().diasRestantes());
        assertTrue(porVencer.stream().noneMatch(p -> p.dni().equals("90000003")));
    }

    private void conservacionYProteccion(DataSource ds, PagoService pagos, SocioService socios, LocalDate hoy) throws Exception {
        assertEquals(9, socios.asistenciasDisponibles("90000002"));
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("UPDATE membresia SET nombre='Catálogo nuevo', precio_sugerido=550, duracion_dias=15,"
                    + "asistencias_por_semana=6,tipo_membresia='MIXTA' WHERE id_membresia=9002");
        }
        socios.registrarAsistencia("90000002");
        var contrato = socios.buscarMembresiasPorSocio("90000002").get(0);
        assertEquals("Plan experimental", contrato.nombreMembresia());
        assertEquals(new BigDecimal("200.00"), contrato.precio());
        assertEquals(30, contrato.duracionContratada());
        assertEquals(2, contrato.cupoSemanalContratado());
        assertEquals("FUNCIONAL", socios.membresiaVigenteSocio("90000002").tipoMembresia().name());
        assertEquals("Plan experimental", socios.buscarPagosPorDni("90000002").get(0).detalles().get(0).nombre());
        assertEquals(8, socios.asistenciasDisponibles("90000002"));
        assertFalse(pagos.previsualizarCobertura(comando("90000002", 9002, ModalidadInicio.HOY, null)).cambios().isEmpty());
        assertEquals(1, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='90000002'"));
        pagos.crearPago(comando("90000005", 9002, null, null));
        assertEquals(hoy.plusDays(14), socios.buscarMembresiasPorSocio("90000005").get(0).fechaHasta());
    }

    private void concurrencia(DataSource ds, PagoService pagos, TransactionTemplate tx, LocalDate hoy) throws Exception {
        String dni = "90000006";
        pagos.crearPago(comando(dni, 9001, ModalidadInicio.HOY, null));
        var aplicoPrimera = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);
        var pidPrimera = new CompletableFuture<Integer>();
        var pidSegunda = new CompletableFuture<Integer>();
        var equipo = Executors.newFixedThreadPool(2);
        try {
            var primera = equipo.submit(() -> enTransaccion(tx, ds, pidPrimera, () -> {
                var resultado = renovarConClave(pagos, dni, "n12-legitima-1");
                aplicoPrimera.countDown();
                await(liberar);
                return resultado;
            }));
            await(aplicoPrimera);
            var segunda = equipo.submit(() -> enTransaccion(tx, ds, pidSegunda,
                    () -> renovarConClave(pagos, dni, "n12-legitima-2")));
            int pid1 = pidPrimera.get(5, TimeUnit.SECONDS);
            int pid2 = pidSegunda.get(5, TimeUnit.SECONDS);
            boolean bloqueada = false;
            long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            try (var c = ds.getConnection(); var q = c.prepareStatement("SELECT ? = ANY(pg_blocking_pids(?))")) {
                q.setInt(1, pid1);
                q.setInt(2, pid2);
                while (!bloqueada && System.nanoTime() < limite) {
                    try (var r = q.executeQuery()) { bloqueada = r.next() && r.getBoolean(1); }
                }
            }
            assertTrue(bloqueada, "La segunda renovación debe esperar el bloqueo del socio");
            liberar.countDown();
            assertNotEquals(primera.get(10, TimeUnit.SECONDS), segunda.get(10, TimeUnit.SECONDS));
        } finally {
            liberar.countDown();
            equipo.shutdownNow();
            assertTrue(equipo.awaitTermination(10, TimeUnit.SECONDS));
        }
        try (var c = ds.getConnection(); var s = c.createStatement();
             var r = s.executeQuery("SELECT fecha_inicio,fecha_hasta FROM socio_membresia WHERE dni_socio='90000006' ORDER BY fecha_inicio")) {
            for (var fecha : List.of(hoy, hoy.plusDays(1), hoy.plusDays(2))) {
                assertTrue(r.next());
                assertEquals(fecha, r.getObject(1, LocalDate.class));
                assertEquals(fecha, r.getObject(2, LocalDate.class));
            }
            assertFalse(r.next());
        }
    }

    private int renovarConClave(PagoService pagos, String dni, String clave) {
        var dto = comando(dni, 9001, ModalidadInicio.CONTINUAR, null);
        dto.setIdempotencyKey(clave);
        autenticar();
        try {
            return pagos.crearPago(dto).idPago();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void rollback(DataSource ds, PagoService pagos, TransactionTemplate tx, LocalDate hoy) throws Exception {
        String dni = "90000007";
        insertarPeriodo(ds, dni, hoy.minusDays(2), hoy.plusDays(4));
        var comando = comando(dni, 9001, ModalidadInicio.HOY, null);
        comando.setConfirmacionImpacto(pagos.previsualizarCobertura(comando).token());
        tx.executeWithoutResult(status -> {
            pagos.crearPago(comando);
            status.setRollbackOnly();
        });
        assertEquals(0, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='90000007'"));
        assertEquals(0, cantidad(ds, "SELECT count(*) FROM cambio_cobertura c JOIN socio_membresia sm USING(id_sm) WHERE sm.dni_socio='90000007'"));
        assertEquals(hoy.plusDays(4), pagos.previsualizarCobertura(comando).cambios().get(0).finAnterior());
    }

    private void replayV1(DataSource ds, PagoService pagos) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("""
                    INSERT INTO pago(dni_socio,id_mediopago,dni_empleado,estado,monto,idempotency_key,command_actor,command_fingerprint)
                    VALUES ('90000008',9001,'99999999','PAGADO',200,'n12-legacy','uid:413',
                            'v1:5dae8903ae47dccfabcfb1d1bae5dfbe72c073e86a084b46dbe7800f74f65052')
                    """);
        }
        var dto = comando("90000008", 9002, null, null);
        dto.setIdempotencyKey("n12-legacy");
        autenticar();
        try {
            assertEquals(new BigDecimal("200.00"), pagos.crearPago(dto).monto());
            dto.setModalidadInicio(ModalidadInicio.CONTINUAR);
            assertEquals(409, assertThrows(ResponseStatusException.class, () -> pagos.crearPago(dto))
                    .getStatusCode().value());
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertEquals(0, cantidad(ds, "SELECT count(*) FROM socio_membresia WHERE dni_socio='90000008'"));
        assertEquals(1, cantidad(ds, "SELECT count(*) FROM pago WHERE dni_socio='90000008'"));
    }

    private void probarContratoHttp(GenericWebApplicationContext context, LocalDate hoy) throws Exception {
        var admin = new com.nexo.gestion.entity.Usuario("n12-http");
        admin.setPassword("synthetic");
        admin.setRol(com.nexo.gestion.entity.Rol.ADMIN);
        context.getBean(com.nexo.gestion.repository.UsuarioRepository.class).save(admin);
        var principal = context.getBean(org.springframework.security.core.userdetails.UserDetailsService.class)
                .loadUserByUsername("n12-http");
        var cookie = new jakarta.servlet.http.Cookie("jwt",
                context.getBean(com.nexo.gestion.security.JwtService.class).generarToken(principal));
        MockMvc mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        var mapper = context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);
        var comando = comando("90000005", 9001, ModalidadInicio.PERSONALIZADA, hoy.plusDays(3));
        var json = mapper.writeValueAsString(comando);
        var previa = mvc.perform(post("/pagos/vista-previa-cobertura").cookie(cookie)
                        .contentType("application/json").content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inicio").value(hoy.plusDays(3).toString()))
                .andExpect(jsonPath("$.cambios[0].operacion").value("REEMPLAZO"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(post("/pagos").cookie(cookie).contentType("application/json").content(json))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.impacto.token").isString());
        comando.setConfirmacionImpacto(mapper.readTree(previa).get("token").asText());
        mvc.perform(post("/pagos").cookie(cookie).contentType("application/json")
                        .content(mapper.writeValueAsString(comando))).andExpect(status().isCreated());
        var pagos = context.getBean(PagoService.class);
        assertThrows(IllegalStateException.class,
                () -> pagos.previsualizarCobertura(comando("90000005", 9002, ModalidadInicio.HOY, null)));
        var mismoDia = comando("90000005", 9001, ModalidadInicio.HOY, null);
        var reemplazo = pagos.previsualizarCobertura(mismoDia);
        assertFalse(reemplazo.cambios().get(0).activo());
        mismoDia.setConfirmacionImpacto(reemplazo.token());
        pagos.crearPago(mismoDia);
        assertEquals(1, context.getBean(SocioService.class).buscarSocioPorDni("90000005").diasRestantes());
    }

    private static PagoCreateDTO comando(String dni, int plan, ModalidadInicio modalidad, LocalDate fecha) {
        var dto = new PagoCreateDTO(EstadoPago.PAGADO, dni, 9001, "99999999",
                List.of(new DetallePagoCreateDTO(1, null, null, null, plan)));
        dto.setModalidadInicio(modalidad);
        dto.setFechaInicioMembresia(fecha);
        return dto;
    }

    private static void insertarPeriodo(DataSource ds, String dni, LocalDate inicio, LocalDate fin) throws Exception {
        try (var c = ds.getConnection(); var q = c.prepareStatement("""
                INSERT INTO socio_membresia(dni_socio,id_membresia,activo,fecha_inicio,fecha_hasta,precio)
                VALUES (?,9002,true,?,?,150)
                """)) {
            q.setString(1, dni);
            q.setObject(2, inicio);
            q.setObject(3, fin);
            assertEquals(1, q.executeUpdate());
        }
    }

    private static int cantidad(DataSource ds, String sql) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getInt(1);
        }
    }

    private static void autenticar() {
        var roles = List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"));
        var operador = new com.nexo.gestion.security.NexoUserDetails(413L, "synthetic", "unused", true, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(operador, null, roles));
    }

    private static int enTransaccion(TransactionTemplate tx, DataSource ds, CompletableFuture<Integer> pid,
                                     java.util.function.IntSupplier operacion) {
        return tx.execute(status -> {
            var c = DataSourceUtils.getConnection(ds);
            try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
                assertTrue(r.next());
                pid.complete(r.getInt(1));
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            } finally {
                DataSourceUtils.releaseConnection(c, ds);
            }
            return operacion.getAsInt();
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
