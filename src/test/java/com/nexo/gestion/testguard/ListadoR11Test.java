package com.nexo.gestion.testguard;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.SocioDTO;
import com.nexo.gestion.services.SocioService;
import com.nexo.gestion.services.AsistenciaService;
import java.util.ArrayList;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import com.nexo.gestion.security.JwtService;
import jakarta.servlet.http.Cookie;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ListadoR11Test {
    @Test
    void orderedCategoriesRemainOrderedAcrossPages() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            assertEquals(14, Flyway.configure().dataSource(sandbox.dataSource()).baselineOnMigrate(true)
                    .baselineVersion("0").load().migrate().migrationsExecuted);
            var today = CoberturaTemporal.hoy();
            FixturesRetroactivos.sembrar(sandbox.dataSource(), today);
            FixturesR11.sembrar(sandbox.dataSource(), today);
            FixturesRetroactivos.sql(sandbox.dataSource(), """
                    INSERT INTO asistencia(dni, fecha_hora, estado_asistencia)
                    SELECT '98000001', (DATE '%s' - n + TIME '09:00') AT TIME ZONE 'America/Argentina/Buenos_Aires', 'VALIDA'
                    FROM generate_series(2, 23) n;
                    INSERT INTO descuento(id_descuento,nombre,porcentaje,activo,version)
                    VALUES (9801,'Referencia sintética',10,true,0);
                    UPDATE pago SET id_descuento=9801 WHERE id_pago=9703;
                    UPDATE descuento SET porcentaje=25 WHERE id_descuento=9801;
                    INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
                    SELECT (98100000+n)::text, 'Futuro sintético ' || n, '981' || lpad(n::text,7,'0'),
                           'futuro-' || n || '@example.invalid', DATE '2000-01-01', true
                    FROM generate_series(1,24) n;
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    SELECT (98100000+n)::text, 9701, DATE '%s' + (25-n),
                           DATE '%s' + (54-n), 18000, true FROM generate_series(1,24) n;
                    UPDATE socio SET nombre='Socio sintético empate activo' WHERE dni IN ('98000001','98000002');
                    UPDATE socio_membresia SET fecha_hasta=DATE '%s'+1 WHERE dni_socio IN ('98000001','98000002');
                    UPDATE socio SET nombre='Socio sintético empate vencido' WHERE dni IN ('98000026','98000027');
                    UPDATE socio_membresia SET fecha_hasta=DATE '%s'-1 WHERE dni_socio IN ('98000026','98000027');
                    UPDATE socio SET nombre='Futuro sintético empate' WHERE dni IN ('98100001','98100002');
                    UPDATE socio_membresia SET fecha_inicio=DATE '%s'+1, fecha_hasta=DATE '%s'+30
                    WHERE dni_socio IN ('98100001','98100002');
                    """.formatted(today, today, today, today, today, today, today));
            sandbox.activate();
            var app = new ExperimentalSpring(FullExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.SERVLET);
            app.setApplicationContextFactory(type -> new GenericWebApplicationContext());
            app.addInitializers(context -> {
                ((GenericWebApplicationContext) context).setServletContext(new MockServletContext());
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("r11", Map.of(
                        "spring.jpa.hibernate.ddl-auto", "validate", "spring.jpa.show-sql", false,
                        "spring.devtools.restart.enabled", false, "cron.membresia.notificacion", "-")));
            });
            try (var context = app.run()) {
                FixturesRetroactivos.usuarios(context);
                var service = context.getBean(SocioService.class);
                var dashboard = context.getBean(com.nexo.gestion.services.DashboardService.class).obtenerDashboard();
                assertEquals(dashboard.sociosPorVencer(), dashboard.listaPorVencer().size());
                assertTrue(service.buscarMembresiasPorSocio("98000054").size() > 20);
                assertFalse(dashboard.listaPorVencer().stream().anyMatch(s -> s.dni().equals("98000052")));
                var consecutivo = service.buscarSocioPorDni("98000052");
                var separado = service.buscarSocioPorDni("98000053");
                var futuro = service.buscarSocioPorDni("98000051");
                assertNotNull(consecutivo.idMembresiaVigente());
                assertEquals(consecutivo.contratacionesFuturas().get(0).idSm(), consecutivo.idsExtensionesCoberturaContinua().get(0));
                assertTrue(consecutivo.idsFuturasIndependientes().isEmpty());
                assertTrue(separado.idsExtensionesCoberturaContinua().isEmpty());
                assertEquals(separado.contratacionesFuturas().get(0).idSm(), separado.idsFuturasIndependientes().get(0));
                assertNull(futuro.idMembresiaVigente());
                assertTrue(futuro.idsExtensionesCoberturaContinua().isEmpty());
                assertEquals(1, futuro.idsFuturasIndependientes().size());
                var counts = service.buscarSociosCategorizados(0, 20, null, "TODOS");
                assertEquals(86, counts.totalTodos());
                assertEquals(28, counts.totalActivos());
                assertEquals(26, counts.totalVencidos());
                assertEquals(28, counts.totalFuturos());
                assertEquals(4, counts.totalSinMembresia());
                var asistencia = context.getBean(AsistenciaService.class);
                var firstAttendance = asistencia.buscarAsistenciasPaginadas(0, 20, today.minusDays(30), today, null, "98000001");
                var secondAttendance = asistencia.buscarAsistenciasPaginadas(1, 20, today.minusDays(30), today, null, "98000001");
                assertEquals(23, firstAttendance.totalElements());
                assertEquals(3, secondAttendance.content().size());
                assertTrue(firstAttendance.content().stream().allMatch(a -> a.dni().equals("98000001")));
                assertTrue(secondAttendance.content().stream().allMatch(a -> a.dni().equals("98000001")));
                var partial = asistencia.buscarAsistenciasPaginadas(0, 50, today.minusDays(30), today, "9800000");
                assertTrue(partial.content().stream().anyMatch(a -> a.dni().equals("98000002")));
                var payment = service.buscarPagosPorDni("97000003").stream()
                        .filter(p -> p.idPago() == 9703).findFirst().orElseThrow();
                assertEquals(9701, payment.idMedioPago());
                assertEquals("Efectivo demo", payment.medioPagoNombreActual());
                assertEquals(9801, payment.idDescuento());
                assertEquals(0, payment.monto().compareTo(new java.math.BigDecimal("18000.00")));
                var details = context.getBean(UserDetailsService.class);
                var token = context.getBean(JwtService.class).generarToken(details.loadUserByUsername(FixturesRetroactivos.ADMIN));
                var mvc = webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
                mvc.perform(get("/asistencias").param("desde", today.minusDays(30).toString())
                        .param("q", "9800000").param("size", "50").cookie(new Cookie("jwt", token)))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(24));
                mvc.perform(get("/asistencias").param("desde", today.minusDays(30).toString())
                        .param("dniExacto", "98000001").param("size", "20").param("page", "1")
                        .cookie(new Cookie("jwt", token)))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(23))
                        .andExpect(jsonPath("$.content.length()").value(3));
                mvc.perform(get("/socios/97000003/pagos").cookie(new Cookie("jwt", token)))
                        .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.idPago == 9703)].idDescuento", hasItem(9801)))
                        .andExpect(jsonPath("$[?(@.idPago == 9703)].idMedioPago", hasItem(9701)));
                var future1 = service.buscarSociosCategorizados(0, 20, "Futuro sintético", "FUTUROS");
                var future2 = service.buscarSociosCategorizados(1, 20, "Futuro sintético", "FUTUROS");
                var future = new ArrayList<SocioDTO>(future1.socios());
                future.addAll(future2.socios());
                assertEquals(24, future.size());
                assertEquals(28, service.buscarSociosCategorizados(0, 20, null, "FUTUROS").totalElements());
                for (int i = 1; i < future.size(); i++) {
                    assertFalse(future.get(i - 1).contratacionesFuturas().get(0).fechaInicio()
                            .isAfter(future.get(i).contratacionesFuturas().get(0).fechaInicio()));
                    if (future.get(i - 1).contratacionesFuturas().get(0).fechaInicio()
                            .equals(future.get(i).contratacionesFuturas().get(0).fechaInicio())) {
                        assertTrue(future.get(i - 1).dni().compareTo(future.get(i).dni()) < 0);
                    }
                }
                for (var category : new String[] {"ACTIVOS", "VENCIDOS"}) {
                    var first = service.buscarSociosCategorizados(0, 20, "Socio sintético", category);
                    var second = service.buscarSociosCategorizados(1, 20, "Socio sintético", category);
                    assertTrue(first.totalElements() > 20);
                    var all = new ArrayList<SocioDTO>(first.socios());
                    all.addAll(second.socios());
                    assertEquals(first.totalElements(), all.size());
                    var values = all.stream().map(s -> category.equals("ACTIVOS") ? s.diasRestantes() : s.diasVencidos()).toList();
                    for (int i = 1; i < values.size(); i++) {
                        assertTrue(values.get(i - 1) <= values.get(i), category);
                        if (values.get(i - 1).equals(values.get(i))) {
                            assertTrue(all.get(i - 1).dni().compareTo(all.get(i).dni()) < 0, category);
                        }
                    }
                }
            }
        }
    }
}
