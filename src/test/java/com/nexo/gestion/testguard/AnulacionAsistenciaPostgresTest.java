package com.nexo.gestion.testguard;

import com.nexo.gestion.controller.PagoController;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.ModalidadInicio;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.entity.EstadoPago;
import com.nexo.gestion.exceptions.AsistenciaDiariaException;
import com.nexo.gestion.exceptions.ConfirmacionCoberturaException;
import com.nexo.gestion.exceptions.GlobalExceptionHandler;
import com.nexo.gestion.services.DashboardService;
import com.nexo.gestion.services.PagoService;
import com.nexo.gestion.services.SocioService;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnulacionAsistenciaPostgresTest {
    @Test
    void disponibilidadConsideraAsistenciaHistoricaSinAtribuir() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate();
            sembrar(ds);
            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var l = new Laboratorio(ds, context.getBean(PagoService.class), context.getBean(SocioService.class),
                        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)),
                        context.getBean(EntityManager.class), CoberturaTemporal.hoy());
                asistenciaSinSnapshot(l);
                disponibilidadSnapshotYEmpate(l);
                disponibilidadIlimitada(l);
            }
        }
    }

    @Test
    void revisionFocalizadaContratoCompartidoYFechaComercial() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0");
            assertEquals(10, flyway.target("10").load().migrate().migrationsExecuted);
            sembrar(ds);
            Instant instante = Instant.now();
            LocalDate hoy = CoberturaTemporal.fechaComercial(instante);
            sembrarRevision(ds, hoy);
            assertEquals(2, flyway.target("12").load().migrate().migrationsExecuted);
            assertEquals(1, flyway.target("13").load().migrate().migrationsExecuted);
            assertEquals(1, flyway.target("14").load().migrate().migrationsExecuted);
            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var l = new Laboratorio(ds, context.getBean(PagoService.class), context.getBean(SocioService.class),
                        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)),
                        context.getBean(EntityManager.class), hoy);
                assertAll(
                        () -> verificarRechazoCompartido(l),
                        () -> verificarFechaComercial(l, context.getBean(DashboardService.class), instante),
                        () -> verificarCoberturaFutura(l));
            }
        }
    }

    private static void sembrarRevision(DataSource ds, LocalDate hoy) throws SQLException {
        // Fixture V10 de la revisión: dos pagos comparten 9901; 9902 vence hoy; 9903 comienza en cuatro días.
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("""
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,activo,fecha_inicio,fecha_hasta,precio)
                    VALUES (9901,'%s',9101,true,'%s','%s',100),
                           (9902,'%s',9102,true,'%s','%s',40),
                           (9903,'%s',9102,true,'%s','%s',40)
                    """.formatted(dni(1), hoy, hoy.plusDays(6), dni(2), hoy, hoy,
                    dni(3), hoy.plusDays(4), hoy.plusDays(4)));
            s.executeUpdate("""
                    INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto)
                    VALUES (9901,'PAGADO','%s','91999999',9101,100),
                           (9902,'PAGADO','%s','91999999',9101,100)
                    """.formatted(dni(1), dni(1)));
            s.executeUpdate("""
                    INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario)
                    VALUES (9901,1,9901,1,100),(9902,1,9901,1,100)
                    """);
            s.executeUpdate("""
                    INSERT INTO detalle_pago(id_pago,numero,id_producto,cantidad,precio_unitario)
                    VALUES (9901,2,9101,1,10)
                    """);
            s.executeUpdate("""
                    INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                    VALUES ('%s', '%s 15:00:00', 'VALIDA')
                    """.formatted(dni(1), hoy));
        }
    }

    private static void verificarRechazoCompartido(Laboratorio l) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PagoController(l.pagos))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var antes = estadoContratoCompartido(l);
        for (var request : List.of(delete("/pagos/9901"), patch("/pagos/9901/anular"))) {
            mvc.perform(request).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("misma contratación")));
            assertEquals(antes, estadoContratoCompartido(l));
            assertEquals("PAGADO,PAGADO", valor(l, """
                    SELECT string_agg(estado, ',' ORDER BY id_pago) FROM pago WHERE id_pago IN (9901,9902)
                    """));
            assertEquals("true", valor(l, "SELECT activo::text FROM socio_membresia WHERE id_sm=9901"));
        }
    }

    private static String estadoContratoCompartido(Laboratorio l) throws SQLException {
        return valor(l, """
                SELECT json_build_object(
                    'pagos', (SELECT json_agg(p ORDER BY id_pago) FROM pago p WHERE id_pago IN (9901,9902)),
                    'detalles', (SELECT json_agg(d ORDER BY id_pago,numero) FROM detalle_pago d WHERE id_pago IN (9901,9902)),
                    'contrato', (SELECT row_to_json(sm) FROM socio_membresia sm WHERE id_sm=9901),
                    'producto', (SELECT row_to_json(p) FROM producto p WHERE id_producto=9101),
                    'asistencia', (SELECT row_to_json(a) FROM asistencia a),
                    'historial', (SELECT count(*) FROM cambio_cobertura)
                )::text
                """);
    }

    private static void verificarFechaComercial(Laboratorio l, DashboardService dashboard, Instant instante) {
        l.tx.executeWithoutResult(tx -> {
            String zonaSql = instante.atOffset(ZoneOffset.ofHours(14)).toLocalDate().equals(l.hoy)
                    ? "Etc/GMT+12" : "Pacific/Kiritimati";
            l.em.createNativeQuery("SET LOCAL TIME ZONE '" + zonaSql + "'").executeUpdate();
            assertNotEquals(l.hoy.toString(), l.em.createNativeQuery("SELECT CURRENT_DATE::text").getSingleResult());
            assertEquals(1, l.socios.buscarSocioPorDni(dni(2)).diasRestantes());
            var activos = l.socios.buscarSociosActivos(dni(2), 0, 10);
            assertEquals(1, activos.totalElements());
            assertEquals(dni(2), activos.content().get(0).dni());
            assertEquals(0, l.socios.buscarSociosVencidos(dni(2), 0, 10).totalElements());
            var categorizados = l.socios.buscarSociosCategorizados(0, 10, dni(2), "ACTIVOS");
            assertEquals(1, categorizados.totalActivos());
            assertEquals(1, categorizados.socios().get(0).diasRestantes());
            assertEquals(1, l.socios.buscarSociosExtendidos(0, 10, dni(2), "ACTIVOS").totalElements());
            assertEquals(2, dashboard.obtenerDashboard().sociosActivos());
            assertTrue(dashboard.obtenerDashboard().listaPorVencer().stream()
                    .anyMatch(s -> dni(2).equals(s.dni()) && s.diasRestantes() == 1));
        });
    }

    private static void verificarCoberturaFutura(Laboratorio l) {
        var socio = l.socios.buscarSocioPorDni(dni(3));
        assertNull(socio.diasVencidos());
        assertEquals(1, socio.contratacionesFuturas().size());
        assertEquals(0, l.socios.buscarSociosExtendidos(0, 10, dni(3), "VENCIDOS").totalElements());
        assertEquals(0, l.socios.buscarSociosExtendidos(0, 10, dni(3), "SIN_MEMBRESIA").totalElements());
        for (String filtro : List.of("TODOS", "FUTUROS")) {
            var extendido = l.socios.buscarSociosExtendidos(0, 10, dni(3), filtro);
            assertEquals(1, extendido.totalElements());
            assertEquals(dni(3), extendido.content().get(0).dni());
            var listado = l.socios.buscarSociosCategorizados(0, 10, dni(3), filtro);
            assertEquals(1, listado.totalTodos());
            assertEquals(1, listado.totalFuturos());
            assertEquals(dni(3), listado.socios().get(0).dni());
        }
        var todos = l.socios.buscarSociosEstadisticas();
        assertEquals(15, todos.totalTodos());
        assertEquals(1, todos.totalFuturos());
    }

    @Test
    void reconstruccionAtribucionYContiendaSobreServiciosReales() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            assertEquals(14, flyway.migrate().migrationsExecuted);
            sembrar(ds);
            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var servicios = new Laboratorio(context.getBean(DataSource.class), context.getBean(PagoService.class),
                        context.getBean(SocioService.class),
                        new TransactionTemplate(context.getBean(PlatformTransactionManager.class)),
                        context.getBean(EntityManager.class), CoberturaTemporal.hoy());
                incidenteA(servicios);
                revierteReprogramacionFutura(servicios);
                protegePeriodoIniciado(servicios);
                atribuyeAlternativaYRespetaCupo(servicios);
                validaPendienteConNuevaContratacion(servicios);
                carreras(servicios);
                rollback(servicios);
                asignacionDirecta(servicios);
                conservaReprogramacionPosterior(servicios);
                asistenciaSinSnapshot(servicios);
                reevaluacionTrasReemplazo(servicios);
            }
        }
    }

    private record Laboratorio(DataSource ds, PagoService pagos, SocioService socios, TransactionTemplate tx,
                               EntityManager em, LocalDate hoy) {}

    private static void sembrar(DataSource ds) throws SQLException {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9101,'synthetic')");
            s.executeUpdate("""
                    INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto)
                    VALUES ('91999999','synthetic','91999999','employee13@example.invalid','2000-01-01',9101)
                    """);
            s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9101,'synthetic')");
            s.executeUpdate("""
                    INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
                    VALUES (9101,'Semana',7,100,true,'FUNCIONAL',1),(9102,'Día',1,40,true,'MUSCULACION',NULL),
                           (9103,'Dos semanas',14,150,true,'FUNCIONAL',1)
                    """);
            for (int i = 1; i <= 15; i++) {
                String dni = dni(i);
                s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)"
                        + " VALUES ('" + dni + "','synthetic','" + dni + "','n13-" + i
                        + "@example.invalid','2000-01-01',false)");
            }
            s.executeUpdate("""
                    INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version)
                    VALUES (9101,'synthetic',10,5,true,0)
                    """);
        }
    }

    private static void incidenteA(Laboratorio l) throws SQLException {
        String dni = dni(1);
        l.pagos.crearPago(comando(dni, 9101, null, false));
        var duplicado = l.pagos.crearPago(comando(dni, 9101, null, false));
        var legitimo = l.pagos.crearPago(comando(dni, 9101, null, false));
        l.pagos.crearPago(comando(dni, 9102, l.hoy.plusDays(30), false));
        int idLegitimo = contrato(l, legitimo.idPago());
        l.pagos.eliminarPago(duplicado.idPago());

        assertEquals("ELIMINADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + duplicado.idPago()));
        assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + legitimo.idPago()));
        assertEquals(idLegitimo, contrato(l, legitimo.idPago()));
        assertEquals(List.of(l.hoy, l.hoy.plusDays(7), l.hoy.plusDays(30)), iniciosActivos(l, dni));
        assertEquals(l.hoy.plusDays(14), fecha(l, "inicio_contratado", idLegitimo));
        assertEquals(l.hoy.plusDays(13), fecha(l, "fecha_hasta", idLegitimo));
        assertEquals("100.00", valor(l, "SELECT monto::text FROM pago WHERE id_pago=" + legitimo.idPago()));
        assertEquals("RECONSTRUCCION", valor(l, "SELECT operacion FROM cambio_cobertura WHERE id_sm=" + idLegitimo));
    }

    private static void revierteReprogramacionFutura(Laboratorio l) throws SQLException {
        String dni = dni(2);
        l.pagos.crearPago(comando(dni, 9102, null, false));
        var original = l.pagos.crearPago(comando(dni, 9101, null, false));
        var nueva = comando(dni, 9102, l.hoy.plusDays(1), false);
        nueva.setConfirmacionImpacto(l.pagos.previsualizarCobertura(nueva).token());
        var insertado = l.pagos.crearPago(nueva);
        var posterior = l.pagos.crearPago(comando(dni, 9101, null, false));
        int idOriginal = contrato(l, original.idPago());
        int idPosterior = contrato(l, posterior.idPago());
        assertEquals(l.hoy.plusDays(2), fecha(l, "fecha_inicio", idOriginal));
        l.pagos.anularPago(insertado.idPago());
        assertEquals(l.hoy.plusDays(1), fecha(l, "fecha_inicio", idOriginal));
        assertEquals(l.hoy.plusDays(8), fecha(l, "fecha_inicio", idPosterior));
        assertEquals(l.hoy.plusDays(9), fecha(l, "inicio_contratado", idPosterior));
        assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + posterior.idPago()));
        assertEquals(2, numero(l, "SELECT count(*) FROM cambio_cobertura WHERE id_pago=" + insertado.idPago()
                + " AND operacion='RECONSTRUCCION'"));
    }

    private static void protegePeriodoIniciado(Laboratorio l) throws SQLException {
        String dni = dni(3);
        var anterior = l.pagos.crearPago(comando(dni, 9101, null, false));
        var futuro = l.pagos.crearPago(comando(dni, 9101, null, false));
        var pretendeReemplazar = comando(dni, 9101, l.hoy.plusDays(2), false);
        pretendeReemplazar.setConfirmacionImpacto(l.pagos.previsualizarCobertura(pretendeReemplazar).token());
        var reemplazo = l.pagos.crearPago(pretendeReemplazar);
        var posterior = l.pagos.crearPago(comando(dni, 9101, null, false));
        var inicios = iniciosActivos(l, dni);
        var conflicto = assertThrows(ConfirmacionCoberturaException.class, () -> l.pagos.eliminarPago(reemplazo.idPago()));
        assertEquals(contrato(l, anterior.idPago()), conflicto.impacto().cambios().get(0).idContrato());
        assertEquals(inicios, iniciosActivos(l, dni));
        for (var pago : List.of(anterior, futuro, reemplazo, posterior)) {
            assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + pago.idPago()));
        }
    }

    private static void atribuyeAlternativaYRespetaCupo(Laboratorio l) throws SQLException {
        String dni = dni(4);
        var original = l.pagos.crearPago(comando(dni, 9101, null, false));
        int idOriginal = contrato(l, original.idPago());
        // Solapamiento sintético heredado: la reevaluación debe poder elegir una sola cobertura.
        int alternativo;
        try (var c = l.ds.getConnection(); var q = c.prepareStatement("""
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo,
                    inicio_contratado,fin_contratado,duracion_contratada,nombre_plan_contratado,
                    tipo_contratado,cupo_semanal_contratado,modalidad_inicio)
                VALUES (?,9101,?,?,100,true,?,?,7,'Alternativa','FUNCIONAL',1,'HOY') RETURNING id_sm
                """)) {
            q.setString(1, dni);
            q.setObject(2, l.hoy);
            q.setObject(3, l.hoy.plusDays(6));
            q.setObject(4, l.hoy);
            q.setObject(5, l.hoy.plusDays(6));
            try (var r = q.executeQuery()) { assertTrue(r.next()); alternativo = r.getInt(1); }
        }
        l.socios.registrarAsistencia(dni);
        assertEquals(idOriginal, numero(l, "SELECT id_sm FROM asistencia WHERE dni='" + dni + "'"));
        var instanteOriginal = valor(l, "SELECT fecha_hora::text FROM asistencia WHERE dni='" + dni + "'");
        insertarAsistencia(l, dni, l.hoy.plusDays(1), "PENDIENTE");
        l.pagos.anularPago(original.idPago());
        assertEquals(2, numero(l, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "'"));
        assertEquals(alternativo, numero(l, "SELECT id_sm FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='VALIDA'"));
        assertEquals(instanteOriginal, valor(l, "SELECT fecha_hora::text FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='VALIDA'"));
        assertEquals(1, numero(l, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='PENDIENTE' AND id_sm IS NULL"));
        assertEquals(0, l.socios.asistenciasDisponibles(dni));
    }

    private static void validaPendienteConNuevaContratacion(Laboratorio l) throws SQLException {
        String dni = dni(5);
        l.socios.registrarAsistencia(dni);
        String instante = valor(l, "SELECT fecha_hora::text FROM asistencia WHERE dni='" + dni + "'");
        comprobarAsistencia(l, dni, "PENDIENTE", null);
        var pago = l.pagos.crearPago(comando(dni, 9101, null, false));
        comprobarAsistencia(l, dni, "VALIDA", contrato(l, pago.idPago()));
        l.pagos.anularPago(pago.idPago());
        comprobarAsistencia(l, dni, "PENDIENTE", null);
        assertEquals(instante, valor(l, "SELECT fecha_hora::text FROM asistencia WHERE dni='" + dni + "'"));
        assertThrows(AsistenciaDiariaException.class, () -> l.socios.registrarAsistencia(dni));
    }

    private static void carreras(Laboratorio l) throws Exception {
        String mixto = dni(6);
        var pago = l.pagos.crearPago(comando(mixto, 9101, null, true));
        l.socios.registrarAsistencia(mixto);
        assertEquals(4, stock(l));
        comprobarEspera(l, "dos reversiones", () -> l.pagos.anularPago(pago.idPago()),
                () -> assertThrows(IllegalStateException.class, () -> l.pagos.anularPago(pago.idPago())));
        assertEquals("ANULADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + pago.idPago()));
        assertThrows(IllegalStateException.class, () -> l.pagos.eliminarPago(pago.idPago()));
        assertEquals(5, stock(l));
        assertEquals(2, numero(l, "SELECT version FROM producto WHERE id_producto=9101"));
        comprobarAsistencia(l, mixto, "PENDIENTE", null);

        String renovacion = dni(7);
        var anterior = l.pagos.crearPago(comando(renovacion, 9101, null, false));
        var nuevo = comprobarEspera(l, "renovación y anulación", () -> l.pagos.anularPago(anterior.idPago()),
                () -> l.pagos.crearPago(comando(renovacion, 9101, null, false)));
        assertEquals(l.hoy, fecha(l, "fecha_inicio", contrato(l, nuevo.idPago())));

        String asistenciaAlta = dni(8);
        comprobarEspera(l, "asistencia y renovación", () -> l.pagos.crearPago(comando(asistenciaAlta, 9101, null, false)),
                () -> l.socios.registrarAsistencia(asistenciaAlta));
        var asignado = l.socios.buscarMembresiasPorSocio(asistenciaAlta).get(0).idSm();
        comprobarAsistencia(l, asistenciaAlta, "VALIDA", asignado);

        String asistenciaAnulacion = dni(9);
        var vigente = l.pagos.crearPago(comando(asistenciaAnulacion, 9101, null, false));
        comprobarEspera(l, "asistencia y anulación", () -> l.pagos.anularPago(vigente.idPago()),
                () -> l.socios.registrarAsistencia(asistenciaAnulacion));
        comprobarAsistencia(l, asistenciaAnulacion, "PENDIENTE", null);

        String pendientePrimero = dni(13);
        var convierte = comprobarEspera(l, "renovación espera una asistencia pendiente",
                () -> l.socios.registrarAsistencia(pendientePrimero),
                () -> l.pagos.crearPago(comando(pendientePrimero, 9101, null, false)));
        comprobarAsistencia(l, pendientePrimero, "VALIDA", contrato(l, convierte.idPago()));

        String validaPrimero = dni(14);
        var paraAnular = l.pagos.crearPago(comando(validaPrimero, 9101, null, false));
        comprobarEspera(l, "anulación espera una asistencia válida", () -> l.socios.registrarAsistencia(validaPrimero),
                () -> {
                    l.pagos.anularPago(paraAnular.idPago());
                    return null;
                });
        comprobarAsistencia(l, validaPrimero, "PENDIENTE", null);
    }

    private static void rollback(Laboratorio l) throws SQLException {
        String dni = dni(10);
        var mixto = l.pagos.crearPago(comando(dni, 9101, null, true));
        var siguiente = l.pagos.crearPago(comando(dni, 9101, null, false));
        int idActual = contrato(l, mixto.idPago());
        int idSiguiente = contrato(l, siguiente.idPago());
        l.socios.registrarAsistencia(dni);
        l.tx.executeWithoutResult(status -> {
            l.pagos.anularPago(mixto.idPago());
            l.em.flush();
            try (var q = DataSourceUtils.getConnection(l.ds).prepareStatement("""
                    SELECT p.estado, s.stock, a.id_sm, sm.fecha_inicio
                    FROM pago p JOIN asistencia a ON a.dni=p.dni_socio JOIN socio_membresia sm ON a.id_sm=sm.id_sm
                    CROSS JOIN producto s WHERE p.id_pago=? AND s.id_producto=9101
                    """)) {
                q.setInt(1, mixto.idPago());
                try (var r = q.executeQuery()) {
                    assertTrue(r.next());
                    assertEquals("ANULADO", r.getString(1));
                    assertEquals(5, r.getInt(2));
                    assertEquals(idSiguiente, r.getInt(3));
                    assertEquals(l.hoy, r.getObject(4, LocalDate.class));
                }
            } catch (SQLException e) { throw new IllegalStateException(e); }
            status.setRollbackOnly();
        });
        assertEquals(4, stock(l));
        assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + mixto.idPago()));
        assertEquals(l.hoy.plusDays(7), fecha(l, "fecha_inicio", idSiguiente));
        comprobarAsistencia(l, dni, "VALIDA", idActual);
        assertEquals(0, numero(l, "SELECT count(*) FROM cambio_cobertura WHERE id_pago=" + mixto.idPago()));
    }

    private static void asignacionDirecta(Laboratorio l) {
        String dni = dni(8);
        var asignado = l.socios.asignarMembresia(dni, 9102);
        assertEquals(l.hoy.plusDays(7), asignado.fechaInicio());
        assertEquals(asignado.fechaInicio(), asignado.fechaHasta());
        assertEquals(1, asignado.duracionContratada());
    }

    private static void conservaReprogramacionPosterior(Laboratorio l) throws SQLException {
        String dni = dni(11);
        l.pagos.crearPago(comando(dni, 9102, null, false));
        var original = l.pagos.crearPago(comando(dni, 9101, null, false));
        var primera = comando(dni, 9102, l.hoy.plusDays(1), false);
        primera.setConfirmacionImpacto(l.pagos.previsualizarCobertura(primera).token());
        var pagoPrimero = l.pagos.crearPago(primera);
        var segunda = comando(dni, 9102, l.hoy.plusDays(2), false);
        segunda.setConfirmacionImpacto(l.pagos.previsualizarCobertura(segunda).token());
        var pagoPosterior = l.pagos.crearPago(segunda);
        int idOriginal = contrato(l, original.idPago());
        assertEquals(l.hoy.plusDays(3), fecha(l, "fecha_inicio", idOriginal));
        var ex = assertThrows(ConfirmacionCoberturaException.class, () -> l.pagos.anularPago(pagoPrimero.idPago()));
        assertEquals(idOriginal, ex.impacto().cambios().get(0).idContrato());
        assertEquals(l.hoy.plusDays(3), fecha(l, "fecha_inicio", idOriginal));
        assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + pagoPosterior.idPago()));
        assertEquals("PAGADO", valor(l, "SELECT estado FROM pago WHERE id_pago=" + pagoPrimero.idPago()));
    }

    private static void asistenciaSinSnapshot(Laboratorio l) throws SQLException {
        String dni = dni(12);
        try (var c = l.ds.getConnection(); var q = c.prepareStatement("""
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                VALUES (?,9101,?,?,100,true)
                """)) {
            q.setString(1, dni);
            q.setObject(2, l.hoy.minusDays(2));
            q.setObject(3, l.hoy.plusDays(4));
            assertEquals(1, q.executeUpdate());
        }
        insertarAsistencia(l, dni, l.hoy.minusDays(1), "VALIDA");
        var antes = estadoDisponibilidad(l, dni);
        assertEquals(0, l.socios.asistenciasDisponibles(dni));
        assertEquals(antes, estadoDisponibilidad(l, dni));
        l.socios.registrarAsistencia(dni);
        // La visita anterior consume la única asistencia del período heredado de siete días.
        assertEquals(1, numero(l, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='VALIDA' AND id_sm IS NOT NULL"));
        assertEquals(1, numero(l, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='PENDIENTE' AND id_sm IS NULL"));
        assertEquals(0, l.socios.asistenciasDisponibles(dni));
    }

    private static String estadoDisponibilidad(Laboratorio l, String dni) throws SQLException {
        return valor(l, """
                SELECT json_build_object(
                    'socio', (SELECT row_to_json(s) FROM socio s WHERE dni='%s'),
                    'contratos', (SELECT json_agg(sm ORDER BY id_sm) FROM socio_membresia sm WHERE dni_socio='%s'),
                    'asistencias', (SELECT json_agg(a ORDER BY fecha_hora) FROM asistencia a WHERE dni='%s'),
                    'movimientos', (SELECT json_agg(c ORDER BY id) FROM cambio_cobertura c)
                )::text
                """.formatted(dni, dni, dni));
    }

    private static void disponibilidadSnapshotYEmpate(Laboratorio l) throws SQLException {
        String dni = dni(1);
        try (var c = l.ds.getConnection(); var s = c.createStatement()) {
            // Catálogo ilimitado, snapshots limitados: el empate conserva la atribución previa.
            s.executeUpdate("""
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo,
                        inicio_contratado,fin_contratado,duracion_contratada,nombre_plan_contratado,
                        tipo_contratado,cupo_semanal_contratado,modalidad_inicio)
                    VALUES (9201,'%s',9102,'%s','%s',100,true,'%s','%s',7,'Snapshot','FUNCIONAL',1,'HOY'),
                           (9202,'%s',9102,'%s','%s',100,true,'%s','%s',7,'Snapshot','FUNCIONAL',1,'HOY')
                    """.formatted(dni, l.hoy.minusDays(2), l.hoy.plusDays(4), l.hoy.minusDays(2), l.hoy.plusDays(4),
                    dni, l.hoy.minusDays(2), l.hoy.plusDays(4), l.hoy.minusDays(2), l.hoy.plusDays(4)));
            s.executeUpdate("""
                    INSERT INTO asistencia(dni,fecha_hora,estado_asistencia,id_sm)
                    VALUES ('%s','%s 15:00:00','VALIDA',9202)
                    """.formatted(dni, l.hoy.minusDays(1)));
        }
        var antes = estadoDisponibilidad(l, dni);
        assertEquals(1, l.socios.asistenciasDisponibles(dni));
        assertEquals(antes, estadoDisponibilidad(l, dni));
        l.socios.registrarAsistencia(dni);
        assertEquals(9202, numero(l, "SELECT id_sm FROM asistencia WHERE dni='" + dni
                + "' AND fecha_arg(fecha_hora)='" + l.hoy.minusDays(1) + "'"));
        assertEquals(9201, numero(l, "SELECT id_sm FROM asistencia WHERE dni='" + dni
                + "' AND fecha_arg(fecha_hora)='" + l.hoy + "' AND estado_asistencia='VALIDA'"));
        assertEquals(0, l.socios.asistenciasDisponibles(dni));
    }

    private static void disponibilidadIlimitada(Laboratorio l) throws SQLException {
        String dni = dni(2);
        try (var c = l.ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("""
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES ('%s',9102,'%s','%s',100,true)
                    """.formatted(dni, l.hoy.minusDays(2), l.hoy.plusDays(4)));
        }
        insertarAsistencia(l, dni, l.hoy.minusDays(1), "PENDIENTE");
        var antes = estadoDisponibilidad(l, dni);
        assertEquals(Integer.MAX_VALUE, l.socios.asistenciasDisponibles(dni));
        assertEquals(antes, estadoDisponibilidad(l, dni));
        l.socios.registrarAsistencia(dni);
        assertEquals(2, numero(l, "SELECT count(*) FROM asistencia WHERE dni='" + dni
                + "' AND estado_asistencia='VALIDA' AND id_sm IS NOT NULL"));
        assertEquals(Integer.MAX_VALUE, l.socios.asistenciasDisponibles(dni));
    }

    private static void reevaluacionTrasReemplazo(Laboratorio l) throws SQLException {
        String dni = dni(15);
        var inicial = l.pagos.crearPago(comando(dni, 9101, null, false));
        var futuro = l.pagos.crearPago(comando(dni, 9101, null, false));
        l.socios.registrarAsistencia(dni);
        comprobarAsistencia(l, dni, "VALIDA", contrato(l, inicial.idPago()));
        insertarAsistencia(l, dni, l.hoy.plusDays(7), "PENDIENTE");
        insertarAsistencia(l, dni, l.hoy.plusDays(8), "PENDIENTE");
        var reemplazo = comando(dni, 9103, l.hoy, false);
        var impacto = l.pagos.previsualizarCobertura(reemplazo);
        assertEquals(2, impacto.cambios().size());
        reemplazo.setConfirmacionImpacto(impacto.token());
        int idNuevo = contrato(l, l.pagos.crearPago(reemplazo).idPago());
        assertEquals(l.hoy.plusDays(14), fecha(l, "fecha_inicio", contrato(l, futuro.idPago())));
        assertEquals(2, numero(l, "SELECT count(*) FROM asistencia WHERE estado_asistencia='VALIDA' AND id_sm=" + idNuevo));
        assertEquals(l.hoy.plusDays(8).toString(), valor(l,
                "SELECT fecha_arg(fecha_hora)::text FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='PENDIENTE'"));
    }

    private static <T> T comprobarEspera(Laboratorio l, String caso, Runnable primera, Supplier<T> segunda) throws Exception {
        var lista = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);
        var pidPrimera = new CompletableFuture<Integer>();
        var pidSegunda = new CompletableFuture<Integer>();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var primeraTarea = pool.submit(() -> l.tx.executeWithoutResult(status -> {
                pidPrimera.complete(pid(l.ds));
                primera.run();
                lista.countDown();
                esperar(liberar);
            }));
            esperar(lista);
            var segundaTarea = pool.submit(() -> l.tx.execute(status -> {
                pidSegunda.complete(pid(l.ds));
                T resultado = segunda.get();
                if (resultado instanceof RuntimeException) status.setRollbackOnly();
                return resultado;
            }));
            boolean bloqueada = false;
            try (var c = l.ds.getConnection(); var q = c.prepareStatement("SELECT ? = ANY(pg_blocking_pids(?))")) {
                q.setInt(1, pidPrimera.get(5, TimeUnit.SECONDS));
                q.setInt(2, pidSegunda.get(5, TimeUnit.SECONDS));
                long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (!bloqueada && System.nanoTime() < limite) {
                    try (var r = q.executeQuery()) { bloqueada = r.next() && r.getBoolean(1); }
                }
            }
            assertTrue(bloqueada, caso);
            liberar.countDown();
            primeraTarea.get(10, TimeUnit.SECONDS);
            return segundaTarea.get(10, TimeUnit.SECONDS);
        } finally {
            liberar.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private static int pid(DataSource ds) {
        var c = DataSourceUtils.getConnection(ds);
        try (var s = c.createStatement(); var r = s.executeQuery("SELECT pg_backend_pid()")) {
            assertTrue(r.next());
            return r.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        } finally {
            DataSourceUtils.releaseConnection(c, ds);
        }
    }

    private static void esperar(CountDownLatch latch) {
        try {
            assertTrue(latch.await(8, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static PagoCreateDTO comando(String dni, int plan, LocalDate inicio, boolean mixto) {
        var detalles = new ArrayList<DetallePagoCreateDTO>();
        detalles.add(new DetallePagoCreateDTO(1, null, null, null, plan));
        if (mixto) detalles.add(new DetallePagoCreateDTO(1, null, 9101, null, null));
        var dto = new PagoCreateDTO(EstadoPago.PAGADO, dni, 9101, "91999999", detalles);
        dto.setFechaInicioMembresia(inicio);
        dto.setModalidadInicio(inicio == null ? ModalidadInicio.CONTINUAR : ModalidadInicio.PERSONALIZADA);
        return dto;
    }

    private static void insertarAsistencia(Laboratorio l, String dni, LocalDate dia, String estado) throws SQLException {
        try (var c = l.ds.getConnection(); var q = c.prepareStatement("""
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                VALUES (?, cast(? as date) + interval '15 hours', ?)
                """)) {
            q.setString(1, dni);
            q.setObject(2, dia);
            q.setString(3, estado);
            assertEquals(1, q.executeUpdate());
        }
    }

    private static String dni(int i) { return "910000%02d".formatted(i); }

    private static int contrato(Laboratorio l, int pago) throws SQLException {
        return numero(l, "SELECT id_sm FROM detalle_pago WHERE id_sm IS NOT NULL AND id_pago=" + pago);
    }

    private static int stock(Laboratorio l) throws SQLException {
        return numero(l, "SELECT stock FROM producto WHERE id_producto=9101");
    }

    private static LocalDate fecha(Laboratorio l, String columna, int contrato) throws SQLException {
        return LocalDate.parse(valor(l, "SELECT " + columna + "::text FROM socio_membresia WHERE id_sm=" + contrato));
    }

    private static int numero(Laboratorio l, String sql) throws SQLException { return Integer.parseInt(valor(l, sql)); }

    private static String valor(Laboratorio l, String sql) throws SQLException {
        try (var c = l.ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private static List<LocalDate> iniciosActivos(Laboratorio l, String dni) throws SQLException {
        try (var c = l.ds.getConnection(); var q = c.prepareStatement("""
                SELECT fecha_inicio FROM socio_membresia WHERE dni_socio=? AND activo ORDER BY fecha_inicio
                """)) {
            q.setString(1, dni);
            try (var r = q.executeQuery()) {
                var fechas = new ArrayList<LocalDate>();
                while (r.next()) fechas.add(r.getObject(1, LocalDate.class));
                return fechas;
            }
        }
    }

    private static void comprobarAsistencia(Laboratorio l, String dni, String estado, Integer contrato) throws SQLException {
        try (var c = l.ds.getConnection(); var q = c.prepareStatement("""
                SELECT estado_asistencia,id_sm FROM asistencia WHERE dni=?
                """)) {
            q.setString(1, dni);
            try (var r = q.executeQuery()) {
                assertTrue(r.next());
                assertEquals(estado, r.getString(1));
                assertEquals(contrato, r.getObject(2, Integer.class));
                assertFalse(r.next());
            }
        }
    }
}
