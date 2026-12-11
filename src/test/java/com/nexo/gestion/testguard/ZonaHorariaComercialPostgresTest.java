package com.nexo.gestion.testguard;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.domain.RelojComercial;
import com.nexo.gestion.exceptions.AsistenciaDiariaException;
import com.nexo.gestion.repository.AsistenciaRepository;
import com.nexo.gestion.repository.GastoRepository;
import com.nexo.gestion.repository.PagoRepository;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import com.nexo.gestion.repository.SocioRepository;
import com.nexo.gestion.services.DashboardService;
import com.nexo.gestion.services.SocioService;
import com.nexo.gestion.services.FinanzaService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.TimeZone;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifica contra PostgreSQL protegido que el día comercial argentino no depende
 * de la zona de la sesión de PostgreSQL, de la zona de la JVM ni del instante UTC.
 *
 * <p>Instantes usados (todos del 31/03/2026 en Argentina):</p>
 * <ul>
 *   <li>20:59:59 ART = 2026-03-31T23:59:59Z</li>
 *   <li>21:00:00 ART = 2026-04-01T00:00:00Z (el día UTC ya cambió)</li>
 *   <li>23:59:59 ART = 2026-04-01T02:59:59Z</li>
 *   <li>00:00:00 ART del 01/04 = 2026-04-01T03:00:00Z</li>
 * </ul>
 */
class ZonaHorariaComercialPostgresTest {

    private static final Instant ANTES_DE_LAS_21 = Instant.parse("2026-03-31T23:59:59Z");
    private static final Instant A_LAS_21 = Instant.parse("2026-04-01T00:00:00Z");
    private static final Instant FIN_DEL_DIA = Instant.parse("2026-04-01T02:59:59Z");
    private static final Instant DIA_SIGUIENTE = Instant.parse("2026-04-01T03:00:00Z");
    private static final LocalDate DIA_COMERCIAL = LocalDate.of(2026, 3, 31);
    private static final LocalDate DIA_SIGUIENTE_COMERCIAL = LocalDate.of(2026, 4, 1);

    @Test
    void elDiaComercialSeMantieneEstableEnTodoElCambioDeDia() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            assertEquals(14, flyway.migrate().migrationsExecuted);
            assertTrue(flyway.validateWithResult().validationSuccessful);

            prepararDatos(ds);

            try (var c = ds.getConnection(); var s = c.createStatement()) {
                // El contenedor corre en UTC: replicamos la condición real del defecto.
                assertEquals("UTC", unicoTexto(s.executeQuery("SHOW TIME ZONE")));
                assertEquals(1L, unicoLong(s.executeQuery(
                        "SELECT COUNT(*) FROM asistencia WHERE fecha_hora::date = DATE '2026-03-31'")),
                        "La comparación UTC pierde las asistencias desde las 21:00 ART");
                assertEquals(3L, unicoLong(s.executeQuery(
                        "SELECT COUNT(*) FROM asistencia WHERE fecha_arg(fecha_hora) = DATE '2026-03-31'")));
                assertEquals("2026-03-31 21:00:00", unicoTexto(s.executeQuery("""
                        SELECT to_char(fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires',
                                       'YYYY-MM-DD HH24:MI:SS')
                        FROM asistencia WHERE dni = '70000002'
                        """)));
            }

            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var asistencias = context.getBean(AsistenciaRepository.class);
                var socios = context.getBean(SocioRepository.class);
                var pagos = context.getBean(PagoRepository.class);
                var gastos = context.getBean(GastoRepository.class);
                var dashboard = context.getBean(DashboardService.class);
                var finanzas = context.getBean(FinanzaService.class);
                var reloj = context.getBean(RelojComercial.class);

                // Independencia de la zona horaria de la JVM.
                ejecutarEnZona("UTC", () -> {
                    verificarDiaComercial(asistencias, socios, pagos, gastos, finanzas, reloj);
                    return null;
                });
                ejecutarEnZona("Pacific/Kiritimati", () -> {
                    verificarDiaComercial(asistencias, socios, pagos, gastos, finanzas, reloj);
                    return null;
                });

                // El panel de simulación mueve la hora sin tocar el reloj del sistema.
                reloj.simularInstante(ANTES_DE_LAS_21);
                assertEquals(DIA_COMERCIAL, reloj.hoy());
                assertEquals(3, dashboard.obtenerDashboard().asistenciasHoy());

                reloj.simularInstante(A_LAS_21);
                assertEquals(DIA_COMERCIAL, reloj.hoy(), "A las 21:00 ART sigue siendo el mismo día comercial");
                assertEquals(3, dashboard.obtenerDashboard().asistenciasHoy());
                assertEquals(0, comparar(finanzas.obtenerGananciaDeHoy(), "90.00"),
                        "La imputación financiera sigue siendo la del 31/03");

                reloj.simularInstante(FIN_DEL_DIA);
                assertEquals(DIA_COMERCIAL, reloj.hoy());
                assertEquals(3, dashboard.obtenerDashboard().asistenciasHoy());

                reloj.simularInstante(DIA_SIGUIENTE);
                assertEquals(DIA_SIGUIENTE_COMERCIAL, reloj.hoy());
                assertEquals(1, dashboard.obtenerDashboard().asistenciasHoy());
                assertEquals(0, comparar(finanzas.obtenerGananciaDeHoy(), "180.00"));

                reloj.reiniciarSimulacion();

                // Conservación histórica: los instantes guardados no se reescriben.
                try (var c = ds.getConnection(); var s = c.createStatement()) {
                    assertEquals("2026-04-01 00:00:00+00", unicoTexto(s.executeQuery(
                            "SELECT fecha_hora::text FROM asistencia WHERE dni = '70000002'")));
                    assertEquals(2026, unicoLong(s.executeQuery(
                            "SELECT EXTRACT(YEAR FROM fecha_arg(fecha_hora)) FROM asistencia WHERE dni = '70000002'")));
                }
            }
        }
    }

    @Test
    void laCoberturaQueVenceHoySobreviveHastaLaMedianocheComercial() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            assertEquals(14, Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate().migrationsExecuted);

            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("INSERT INTO socio(dni, nombre, telefono, email, fecha_nacimiento, activo)"
                        + " VALUES ('70000005', 'synthetic', '70000005', 'member-coverage@example.invalid',"
                        + " '2000-01-01', true)");
                s.executeUpdate("""
                        INSERT INTO membresia(id_membresia, nombre, duracion_dias, precio_sugerido, activo,
                                              tipo_membresia, asistencias_por_semana)
                        VALUES (9201, 'Plan de un mes', 31, 100, true, 'FUNCIONAL', NULL)
                        """);
                s.executeUpdate("""
                        INSERT INTO socio_membresia(id_sm, dni_socio, id_membresia, fecha_inicio, fecha_hasta,
                                                    precio, activo)
                        VALUES (9201, '70000005', 9201, DATE '2026-03-01', DATE '2026-03-31', 100, true)
                        """);
            }

            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var socioService = context.getBean(SocioService.class);
                var contratos = context.getBean(SocioMembresiaRepository.class);
                var reloj = context.getBean(RelojComercial.class);

                // 21:00 ART del último día de la cobertura: el día UTC ya cambió.
                reloj.simularInstante(A_LAS_21);
                assertEquals(DIA_COMERCIAL, reloj.hoy());
                assertTrue(contratos.estaActivoHoy("70000005", DIA_COMERCIAL),
                        "La membresía que vence hoy sigue vigente a las 21:00 ART");
                assertFalse(contratos.estaActivoHoy("70000005", DIA_SIGUIENTE_COMERCIAL));

                var asistencia = socioService.registrarAsistencia("70000005");
                assertEquals(DIA_COMERCIAL, CoberturaTemporal.fechaComercial(
                        CoberturaTemporal.instanteComercial(asistencia.fechaHora())));
                try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("""
                        SELECT fecha_arg(fecha_hora), id_sm, estado_asistencia FROM asistencia
                        WHERE dni = '70000005'
                        """)) {
                    assertTrue(r.next());
                    assertEquals(DIA_COMERCIAL, r.getObject(1, LocalDate.class));
                    assertEquals(9201, r.getInt(2), "La visita se imputa a la cobertura que vence hoy");
                    assertEquals("VALIDA", r.getString(3));
                }

                // 23:59:59 ART: sigue siendo el mismo día comercial, no se permite otra visita.
                reloj.simularInstante(FIN_DEL_DIA);
                assertEquals(DIA_COMERCIAL, reloj.hoy());
                assertThrows(AsistenciaDiariaException.class, () -> socioService.registrarAsistencia("70000005"));

                // 00:00 ART del día siguiente: la cobertura venció y la visita queda pendiente.
                reloj.simularInstante(DIA_SIGUIENTE);
                assertEquals(DIA_SIGUIENTE_COMERCIAL, reloj.hoy());
                assertFalse(contratos.estaActivoHoy("70000005", DIA_SIGUIENTE_COMERCIAL));
                socioService.registrarAsistencia("70000005");
                try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("""
                        SELECT fecha_arg(fecha_hora), id_sm, estado_asistencia FROM asistencia
                        WHERE dni = '70000005' AND fecha_arg(fecha_hora) = DATE '2026-04-01'
                        """)) {
                    assertTrue(r.next());
                    assertNull(r.getObject(2), "Sin cobertura vigente la visita no se imputa a un contrato");
                    assertEquals("PENDIENTE", r.getString(3));
                }

                // La cobertura histórica no se reescribe con la simulación.
                try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("""
                        SELECT fecha_inicio, fecha_hasta FROM socio_membresia WHERE id_sm = 9201
                        """)) {
                    assertTrue(r.next());
                    assertEquals(LocalDate.of(2026, 3, 1), r.getObject(1, LocalDate.class));
                    assertEquals(LocalDate.of(2026, 3, 31), r.getObject(2, LocalDate.class));
                }
                reloj.reiniciarSimulacion();
            }
        }
    }

    private static void verificarDiaComercial(AsistenciaRepository asistencias, SocioRepository socios,
            PagoRepository pagos, GastoRepository gastos, FinanzaService finanzas, RelojComercial reloj) {
        assertEquals(3, asistencias.contarAsistenciasEnRango(
                CoberturaTemporal.inicioDia(DIA_COMERCIAL), CoberturaTemporal.finDiaExclusivo(DIA_COMERCIAL)));
        assertEquals(1, asistencias.contarAsistenciasEnRango(
                CoberturaTemporal.inicioDia(DIA_SIGUIENTE_COMERCIAL),
                CoberturaTemporal.finDiaExclusivo(DIA_SIGUIENTE_COMERCIAL)));

        assertTrue(asistencias.existeEnFecha("70000002", DIA_COMERCIAL));
        assertFalse(asistencias.existeEnFecha("70000002", DIA_SIGUIENTE_COMERCIAL));
        assertEquals(1L, socios.asistenciasEnFecha("70000002", DIA_COMERCIAL));

        assertEquals(0, comparar(pagos.totalRecaudadoHoy(DIA_COMERCIAL), "100.00"));
        assertEquals(0, comparar(pagos.totalRecaudadoHoy(DIA_SIGUIENTE_COMERCIAL), "200.00"));
        assertEquals(0, comparar(pagos.totalRecaudadoMes(DIA_COMERCIAL), "100.00"));
        assertEquals(0, comparar(pagos.totalRecaudadoMes(DIA_SIGUIENTE_COMERCIAL), "200.00"));
        assertEquals(0, comparar(gastos.totalGastadoHoy(DIA_COMERCIAL), "10.00"));
        assertEquals(0, comparar(gastos.totalGastadoHoy(DIA_SIGUIENTE_COMERCIAL), "20.00"));

        reloj.simularInstante(A_LAS_21);
        assertEquals(0, comparar(finanzas.obtenerGananciaDeHoy(), "90.00"));
        reloj.simularInstante(DIA_SIGUIENTE);
        assertEquals(0, comparar(finanzas.obtenerGananciaDeHoy(), "180.00"));
    }

    private static void prepararDatos(javax.sql.DataSource ds) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO puesto(id_puesto, nombre) VALUES (9101, 'synthetic')");
            s.executeUpdate("INSERT INTO empleado(dni, nombre, telefono, email, fecha_nacimiento, id_puesto)"
                    + " VALUES ('80000001', 'synthetic', '80000001', 'employee-tz@example.invalid', '2000-01-01', 9101)");
            s.executeUpdate("INSERT INTO medio_pago(id_mediopago, nombre) VALUES (9101, 'synthetic')");
            for (int i = 1; i <= 4; i++) {
                s.executeUpdate("INSERT INTO socio(dni, nombre, telefono, email, fecha_nacimiento, activo)"
                        + " VALUES ('7000000" + i + "', 'synthetic', '7000000" + i
                        + "', 'member-tz" + i + "@example.invalid', '2000-01-01', true)");
            }
            s.executeUpdate("""
                    INSERT INTO asistencia(dni, fecha_hora, estado_asistencia) VALUES
                      ('70000001', '2026-03-31 20:59:59-03', 'VALIDA'),
                      ('70000002', '2026-03-31 21:00:00-03', 'VALIDA'),
                      ('70000003', '2026-03-31 23:59:59-03', 'VALIDA'),
                      ('70000004', '2026-04-01 00:00:00-03', 'VALIDA')
                    """);
            s.executeUpdate("""
                    INSERT INTO pago(id_mediopago, dni_empleado, dni_socio, estado, fecha, monto) VALUES
                      (9101, '80000001', '70000001', 'PAGADO', DATE '2026-03-31', 100.00),
                      (9101, '80000001', '70000002', 'PAGADO', DATE '2026-04-01', 200.00)
                    """);
            // gasto.fecha guarda hora de pared comercial (timestamp sin zona).
            s.executeUpdate("""
                    INSERT INTO gasto(fecha, monto, categoria, proveedor, id_mediopago, activo) VALUES
                      (TIMESTAMP '2026-03-31 21:30:00', 10.00, 'ALQUILER', 'synthetic', 9101, true),
                      (TIMESTAMP '2026-04-01 00:10:00', 20.00, 'ALQUILER', 'synthetic', 9101, true)
                    """);
        }
    }

    private static <T> T ejecutarEnZona(String zona, Supplier<T> accion) {
        var anterior = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zona));
            return accion.get();
        } finally {
            TimeZone.setDefault(anterior);
        }
    }

    private static int comparar(BigDecimal valor, String esperado) {
        return valor.compareTo(new BigDecimal(esperado));
    }

    private static String unicoTexto(ResultSet filas) throws Exception {
        assertTrue(filas.next());
        return filas.getString(1);
    }

    private static long unicoLong(ResultSet filas) throws Exception {
        assertTrue(filas.next());
        return filas.getLong(1);
    }
}
