package com.nexo.gestion.testguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.security.JwtService;
import jakarta.servlet.http.Cookie;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.nexo.gestion.testguard.FixturesRetroactivos.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class RetroactividadPostgresTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PREVIA = "/pagos/vista-previa-cobertura";

    @Test
    void continuarVencidaRespetaInterruptorReplayYModalidadHoy() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            sql(ds, """
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES ('97000002',9701,DATE '%1$s'-40,DATE '%1$s'-11,18000,true),
                           ('97000006',9701,DATE '%1$s'-40,DATE '%1$s'-11,18000,true)
                    """.formatted(hoy));
            var comando = pago(COMBINADO, hoy.minusDays(1), hoy.minusDays(10));
            comando.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro", "fechaInicioMembresia"));
            comando.put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "continuar-vencida");
            JsonNode creado;
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox, true)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                var vista = api.enviar(PREVIA, comando, api.empleado(), 200);
                assertEquals(hoy.minusDays(10).toString(), vista.path("inicio").asText());
                comando.put("confirmacionImpacto", vista.path("token").asText());
                creado = api.enviar("/pagos", comando, api.empleado(), 201);
                assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE idempotency_key='continuar-vencida' AND command_fingerprint LIKE 'v4:%'"));
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM pago p JOIN detalle_pago d USING(id_pago)
                        JOIN socio_membresia nuevo USING(id_sm)
                        JOIN socio_membresia anterior ON anterior.id_sm=nuevo.id_predecesor
                        WHERE p.idempotency_key='continuar-vencida' AND anterior.fecha_hasta=DATE '%s'-11
                        """.formatted(hoy)));
                var desdeHoy = comando.deepCopy().put("dniSocio", TRANSACCION).put("modalidadInicio", "HOY")
                        .put("idempotencyKey", "desde-hoy-vencida");
                desdeHoy.remove("confirmacionImpacto");
                assertEquals(hoy.toString(), api.enviar(PREVIA, desdeHoy, api.empleado(), 200).path("inicio").asText());
            }
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox, false)) {
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                assertEquals(creado, api.enviar("/pagos", comando, api.empleado(), 201));
                var nueva = comando.deepCopy().put("dniSocio", TRANSACCION).put("idempotencyKey", "continuar-disabled");
                nueva.remove("confirmacionImpacto");
                api.enviar(PREVIA, nueva, api.empleado(), 409);
                api.enviar("/pagos", nueva, api.empleado(), 409);
                assertEquals(0, numero(ds, "SELECT count(*) FROM pago WHERE idempotency_key='continuar-disabled'"));
            }
        }
    }

    @Test
    void intencionesDistintasEsperanPorSocioYNoDuplicanCobertura() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox, true)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                for (var dni : java.util.List.of(COMBINADO, TRANSACCION, TARDIO)) {
                    var primero = pago(dni, hoy.minusDays(2), dni.equals(TARDIO) ? hoy : hoy.minusDays(2));
                    var segundo = pago(dni, hoy.minusDays(1), dni.equals(TRANSACCION) ? hoy : hoy.minusDays(1));
                    for (var comando : java.util.List.of(primero, segundo)) {
                        comando.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
                        comando.put("idempotencyKey", comando == primero ? "primera-" + dni : "segunda-" + dni);
                        comando.put("confirmacionImpacto", api.enviar(PREVIA, comando, api.empleado(), 200).path("token").asText());
                    }
                    var ejecutor = Executors.newFixedThreadPool(2);
                    try (var bloqueo = ds.getConnection(); var st = bloqueo.createStatement()) {
                        bloqueo.setAutoCommit(false);
                        st.execute("SELECT dni FROM socio WHERE dni='" + dni + "' FOR UPDATE");
                        var a = ejecutor.submit(() -> api.peticion("/pagos", primero, api.empleado()));
                        esperarBloqueos(ds, 1);
                        var b = ejecutor.submit(() -> api.peticion("/pagos", segundo, api.empleado()));
                        esperarBloqueos(ds, 2);
                        bloqueo.commit();
                        assertEquals(201, a.get(20, TimeUnit.SECONDS).getResponse().getStatus());
                        assertEquals(409, b.get(20, TimeUnit.SECONDS).getResponse().getStatus());
                    } finally {
                        ejecutor.shutdownNow();
                    }
                    assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE dni_socio='" + dni + "'"));
                    assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE dni_socio='" + dni + "' AND activo"));
                }
            }
        }
    }

    private void esperarBloqueos(DataSource ds, int cantidad) throws Exception {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < limite) {
            if (numero(ds, """
                    SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock'
                    AND query ILIKE 'SELECT identidad_cobertura FROM socio WHERE dni%FOR UPDATE%'
                    AND cardinality(pg_blocking_pids(pid))>0
                    """) == cantidad) return;
            Thread.sleep(30);
        }
        fail("No se observaron " + cantidad + " solicitudes bloqueadas");
    }

    @Test
    void deshabilitarConservaReplayYReversionDeOperacionesV4() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            sql(ds, """
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES (9790,'97000001',9701,DATE '%1$s'+40,DATE '%1$s'+69,18000,true)
                    """.formatted(hoy));
            var independiente = pago(TARDIO, hoy.minusDays(1), hoy.minusDays(7));
            var dependiente = pago(COMBINADO, hoy.minusDays(1), hoy.minusDays(1));
            for (var comando : java.util.List.of(independiente, dependiente))
                comando.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
            JsonNode primera;
            JsonNode segunda;
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox, true)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                for (var comando : java.util.List.of(independiente, dependiente))
                    comando.put("confirmacionImpacto", api.enviar(PREVIA, comando, api.admin(), 200).path("token").asText());
                primera = api.enviar("/pagos", independiente, api.admin(), 201);
                // La respuesta se pierde: se conserva únicamente el comando confirmado para reintentar.
                segunda = api.enviar("/pagos", dependiente, api.admin(), 201);
                var conflicto = independiente.deepCopy().put("idempotencyKey", "superposicion-definitiva");
                var rechazo = api.enviar("/pagos", conflicto, api.admin(), 409);
                assertEquals("COBERTURA_RETROACTIVA_SUPERPUESTA_SIN_ESCRITURA", rechazo.path("codigo").asText());
                assertEquals(0, numero(ds, "SELECT count(*) FROM pago WHERE idempotency_key='superposicion-definitiva'"));
                var renovacion = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", COMBINADO)
                        .put("idMedioPago", 9701).put("dniEmpleado", "97999999")
                        .put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "v4-dependiente");
                renovacion.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1);
                renovacion.put("confirmacionImpacto", api.enviar(PREVIA, renovacion, api.admin(), 200).path("token").asText());
                api.enviar("/pagos", renovacion, api.admin(), 201);
            }
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox, null)) {
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                var capacidades = api.mvc().perform(get("/pagos/capacidades").cookie(api.admin())).andReturn().getResponse();
                assertFalse(JSON.readTree(capacidades.getContentAsByteArray()).path("coberturaRetroactivaCobroActual").asBoolean());
                assertEquals(primera, api.enviar("/pagos", independiente, api.admin(), 201));
                assertEquals(segunda, api.enviar("/pagos", dependiente, api.admin(), 201));
                api.enviar("/pagos", independiente, api.empleado(), 403);
                assertFalse(api.enviar("/pagos", independiente.deepCopy().put("fechaInicioMembresia", hoy.minusDays(8).toString()), api.admin(), 409).has("codigo"));
                assertEquals(200, api.mvc().perform(get("/pagos/" + primera.path("idPago").asInt())
                        .cookie(api.empleado())).andReturn().getResponse().getStatus());
                assertEquals(200, api.mvc().perform(get("/finanzas").cookie(api.empleado()))
                        .andReturn().getResponse().getStatus());
                var nueva = pago(TRANSACCION, hoy.minusDays(1), hoy.minusDays(3));
                nueva.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
                api.enviar(PREVIA, nueva, api.empleado(), 409);
                api.enviar("/pagos", nueva, api.empleado(), 409);
                assertEquals(0, numero(ds, "SELECT count(*) FROM pago WHERE dni_socio='" + TRANSACCION + "'"));
                for (var original : java.util.List.of(primera, segunda)) {
                    assertEquals(204, api.mvc().perform(patch("/pagos/" + original.path("idPago").asInt() + "/anular")
                            .cookie(api.admin())).andReturn().getResponse().getStatus());
                }
                assertEquals("ANULADO", api.enviar("/pagos", dependiente, api.admin(), 201).path("estado").asText());
                assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE id_sm=9790 AND activo AND fecha_inicio=DATE '" + hoy + "'+40"));
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='v4-dependiente'
                        AND sm.fecha_inicio=DATE '%s' AND sm.id_predecesor IS NULL AND sm.activo
                        """.formatted(hoy)));
                var d9Superpuesta = pago(COMBINADO, hoy.minusDays(2), hoy.minusDays(1))
                        .put("idempotencyKey", "d9-superpuesta");
                assertFalse(api.enviar("/pagos", d9Superpuesta, api.admin(), 409).has("codigo"));
                var tardio = pago(TRANSACCION, hoy.minusDays(2), hoy.minusDays(2));
                tardio.put("confirmacionImpacto", api.enviar(PREVIA, tardio, api.admin(), 200).path("token").asText());
                api.enviar("/pagos", tardio, api.admin(), 201);
                var ordinaria = pago(TRANSACCION, hoy.minusDays(1), null);
                ordinaria.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
                ordinaria.put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "ordinaria-switch");
                ordinaria.put("confirmacionImpacto", api.enviar(PREVIA, ordinaria, api.empleado(), 200).path("token").asText());
                api.enviar("/pagos", ordinaria, api.empleado(), 201);
                comprobarCorreccion(ds, api, hoy);
            }
        }
    }

    @Test
    void cobroActualAdmiteCoberturaAnteriorSinMoverContratos() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            sql(ds, """
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES (9790,'97000001',9701,DATE '%1$s'+40,DATE '%1$s'+69,18000,true)
                    """.formatted(hoy));
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                String[] socios = {TARDIO, COMBINADO, TRANSACCION, AMBIGUO};
                int[] offsets = {-7, -1, 0, 40};
                for (int i = 0; i < socios.length; i++) {
                    var comando = pago(socios[i], hoy.minusDays(1), hoy.plusDays(offsets[i]));
                    comando.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
                    var usuario = i % 2 == 0 ? api.admin() : api.empleado();
                    var vista = api.enviar(PREVIA, comando, usuario, 200);
                    assertEquals(hoy.plusDays(offsets[i]).toString(), vista.path("inicio").asText());
                    assertEquals(hoy.plusDays(offsets[i] + 29).toString(), vista.path("fin").asText());
                    comando.put("confirmacionImpacto", vista.path("token").asText());
                    JsonNode creado;
                    if (i == 0) {
                        var inicio = new CountDownLatch(1);
                        var ejecutor = Executors.newFixedThreadPool(2);
                        try {
                            var primero = ejecutor.submit(() -> { inicio.await(); return api.enviar("/pagos", comando, usuario, 201); });
                            var segundo = ejecutor.submit(() -> { inicio.await(); return api.enviar("/pagos", comando, usuario, 201); });
                            inicio.countDown();
                            creado = primero.get(18, TimeUnit.SECONDS);
                            assertEquals(creado.path("idPago"), segundo.get(18, TimeUnit.SECONDS).path("idPago"));
                        } finally {
                            ejecutor.shutdownNow();
                        }
                    } else {
                        creado = api.enviar("/pagos", comando, usuario, 201);
                    }
                    assertEquals(hoy.toString(), creado.path("fecha").asText());
                    assertEquals(creado.path("idPago"), api.enviar("/pagos", comando, usuario, 201).path("idPago"));
                    assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE id_pago=" + creado.path("idPago").asInt()
                            + " AND fecha=DATE '" + hoy + "' AND monto=18000"));
                    var respuestaFinanzas = api.mvc().perform(get("/finanzas").param("desde", hoy.toString())
                            .param("hasta", hoy.toString()).cookie(api.admin())).andReturn().getResponse();
                    assertEquals(200, respuestaFinanzas.getStatus());
                    var movimientos = JSON.readTree(respuestaFinanzas.getContentAsByteArray()).path("content");
                    assertTrue(java.util.stream.StreamSupport.stream(movimientos.spliterator(), false)
                            .anyMatch(m -> m.path("idReferencia").asInt() == creado.path("idPago").asInt()
                                    && m.path("fecha").asText().startsWith(hoy.toString())));
                    if (i == 1) {
                        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='" + COMBINADO
                                + "' AND estado_asistencia='VALIDA' AND id_sm IS NOT NULL"));
                        assertEquals(204, api.mvc().perform(patch("/pagos/" + creado.path("idPago").asInt()
                                + "/anular").cookie(api.admin())).andReturn().getResponse().getStatus());
                        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='" + COMBINADO
                                + "' AND estado_asistencia='PENDIENTE'"));
                    }
                }
                var conflicto = pago(CORRECCION, hoy.minusDays(1), hoy.minusDays(7));
                conflicto.remove(java.util.List.of("fechaCobro", "motivoRegistroTardio", "referenciaCobro"));
                api.enviar(PREVIA, conflicto, api.empleado(), 409);
                assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE id_sm=9790 AND activo"
                        + " AND fecha_inicio=DATE '" + hoy + "'+40 AND fecha_hasta=DATE '" + hoy + "'+69"));
                assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE id_sm=9703 AND fecha_inicio=DATE '"
                        + hoy + "'+5 AND fecha_hasta=DATE '" + hoy + "'+34"));
            }
        }
    }

    @Test
    void anulacionDeAltaRetroactivaReconstruyeRenovacionPosterior() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                var alta = pago(TARDIO, hoy.minusDays(3), hoy.minusDays(3));
                alta.put("confirmacionImpacto", api.enviar(PREVIA, alta, api.admin(), 200).path("token").asText());
                var original = api.enviar("/pagos", alta, api.admin(), 201);
                var renovacion = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", TARDIO)
                        .put("idMedioPago", 9701).put("dniEmpleado", "97999999")
                        .put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "f2-renovacion");
                renovacion.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1);
                var previa = api.enviar(PREVIA, renovacion, api.admin(), 200);
                assertEquals(hoy.plusDays(27).toString(), previa.path("inicio").asText());
                renovacion.put("confirmacionImpacto", previa.path("token").asText());
                var primera = api.enviar("/pagos", renovacion, api.admin(), 201);
                var segunda = renovacion.deepCopy().put("idempotencyKey", "f2-renovacion-2");
                segunda.remove("confirmacionImpacto");
                var previaSegunda = api.enviar(PREVIA, segunda, api.admin(), 200);
                segunda.put("confirmacionImpacto", previaSegunda.path("token").asText());
                api.enviar("/pagos", segunda, api.admin(), 201);
                assertEquals(2, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key IN ('f2-renovacion','f2-renovacion-2')
                        AND sm.dependencia_conocida AND sm.id_predecesor IS NOT NULL
                        """));
                int primerContrato = numero(ds, """
                        SELECT sm.id_sm FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion'
                        """);
                int segundoContrato = numero(ds, """
                        SELECT sm.id_sm FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion-2'
                        """);
                assertThrows(java.sql.SQLException.class, () -> sql(ds, "UPDATE socio_membresia SET id_predecesor="
                        + segundoContrato + " WHERE id_sm=" + primerContrato));
                assertThrows(java.sql.SQLException.class, () -> sql(ds, "UPDATE socio_membresia SET id_predecesor=9703 WHERE id_sm=" + primerContrato));
                assertThrows(java.sql.SQLException.class, () -> sql(ds, "UPDATE socio_membresia SET id_predecesor="
                        + primerContrato + " WHERE id_sm=" + primerContrato));
                assertEquals(204, api.mvc().perform(patch("/pagos/" + original.path("idPago").asInt() + "/anular")
                        .cookie(api.admin())).andReturn().getResponse().getStatus());
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion'
                        AND sm.activo AND sm.fecha_inicio=DATE '%s' AND sm.fecha_hasta=DATE '%s'+29
                        """.formatted(hoy, hoy)), "La renovación dependiente debe cubrir desde hoy");
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion-2'
                        AND sm.activo AND sm.fecha_inicio=DATE '%s'+30 AND sm.fecha_hasta=DATE '%s'+59
                        AND sm.precio=18000 AND sm.duracion_contratada=30 AND sm.cupo_semanal_contratado=2
                        """.formatted(hoy, hoy)));
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion'
                        AND sm.dependencia_conocida AND sm.id_predecesor IS NULL AND p.estado='PAGADO'
                        """));
                assertEquals(1, numero(ds, "SELECT count(*) FROM cambio_cobertura WHERE id_sm=" + primerContrato
                        + " AND operacion='RECONSTRUCCION' AND dependencia_actualizada AND dependencia_anterior_conocida"
                        + " AND predecesor_anterior IS NOT NULL AND predecesor_nuevo IS NULL"));
                assertEquals(204, api.mvc().perform(patch("/pagos/" + primera.path("idPago").asInt() + "/anular")
                        .cookie(api.admin())).andReturn().getResponse().getStatus());
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-renovacion-2'
                        AND sm.activo AND sm.fecha_inicio=DATE '%s' AND sm.id_predecesor IS NULL
                        AND sm.dependencia_conocida AND p.estado='PAGADO'
                        """.formatted(hoy)));
                assertEquals(409, api.mvc().perform(patch("/pagos/" + primera.path("idPago").asInt() + "/anular")
                        .cookie(api.admin())).andReturn().getResponse().getStatus());
            }
        }
    }

    @Test
    void anulacionRetroactivaRespetaIndependientesYDesconocidos() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0");
            assertEquals(13, flyway.target("13").load().migrate().migrationsExecuted);
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            assertEquals(1, flyway.target("14").load().migrate().migrationsExecuted);
            assertEquals(0, numero(ds, "SELECT count(*) FROM socio_membresia WHERE dependencia_conocida OR id_predecesor IS NOT NULL"));
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                anularHueco(ds, api, hoy);
                var alta = pago(TARDIO, hoy.minusDays(3), hoy.minusDays(3));
                alta.put("confirmacionImpacto", api.enviar(PREVIA, alta, api.admin(), 200).path("token").asText());
                var original = api.enviar("/pagos", alta, api.admin(), 201);
                var personalizado = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", TARDIO)
                        .put("idMedioPago", 9701).put("dniEmpleado", "97999999")
                        .put("modalidadInicio", "PERSONALIZADA").put("fechaInicioMembresia", hoy.plusDays(27).toString())
                        .put("idempotencyKey", "f2-personalizado");
                personalizado.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1);
                personalizado.put("confirmacionImpacto", api.enviar(PREVIA, personalizado, api.admin(), 200).path("token").asText());
                api.enviar("/pagos", personalizado, api.admin(), 201);
                assertEquals(204, api.mvc().perform(patch("/pagos/" + original.path("idPago").asInt() + "/anular")
                        .cookie(api.admin())).andReturn().getResponse().getStatus());
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-personalizado'
                        AND sm.fecha_inicio=DATE '%s'+27 AND sm.id_predecesor IS NULL AND sm.dependencia_conocida
                        AND p.estado='PAGADO'
                        """.formatted(hoy)));
            }
        }
    }

    @Test
    void anulacionDependienteProtegeIniciadosYRevierteFallos() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                for (String dni : new String[] {TARDIO, TRANSACCION}) {
                    var alta = pago(dni, hoy.minusDays(3), hoy.minusDays(3));
                    alta.put("confirmacionImpacto", api.enviar(PREVIA, alta, api.admin(), 200).path("token").asText());
                    var original = api.enviar("/pagos", alta, api.admin(), 201);
                    var renovacion = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", dni)
                            .put("idMedioPago", 9701).put("dniEmpleado", "97999999")
                            .put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "f2-proteccion-" + dni);
                    renovacion.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1);
                    renovacion.put("confirmacionImpacto", api.enviar(PREVIA, renovacion, api.admin(), 200).path("token").asText());
                    api.enviar("/pagos", renovacion, api.admin(), 201);
                    int idPago = original.path("idPago").asInt();
                    int idRenovacion = numero(ds, """
                            SELECT sm.id_sm FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                            JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-proteccion-%s'
                            """.formatted(dni));
                    int validasAntes = numero(ds, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='VALIDA'");
                    if (dni.equals(TARDIO)) {
                        sql(ds, """
                                UPDATE socio_membresia SET fecha_inicio=DATE '%1$s'-31, fecha_hasta=DATE '%1$s'-2
                                WHERE id_sm=(SELECT id_predecesor FROM socio_membresia WHERE id_sm=%2$d);
                                UPDATE socio_membresia SET fecha_inicio=DATE '%1$s'-1, fecha_hasta=DATE '%1$s'+28 WHERE id_sm=%2$d
                                """.formatted(hoy, idRenovacion));
                        assertEquals(409, api.mvc().perform(patch("/pagos/" + idPago + "/anular").cookie(api.admin()))
                                .andReturn().getResponse().getStatus());
                    } else {
                        sql(ds, """
                                ALTER TABLE socio_membresia ADD CONSTRAINT falla_f2_demo
                                CHECK (id_sm<>%d OR fecha_inicio<>DATE '%s')
                                """.formatted(idRenovacion, hoy));
                        try {
                            var respuesta = api.mvc().perform(patch("/pagos/" + idPago + "/anular").cookie(api.admin()))
                                    .andReturn().getResponse();
                            assertTrue(respuesta.getStatus() >= 400);
                        } catch (jakarta.servlet.ServletException expected) {
                            // El fallo SQL se propaga después del rollback.
                        }
                    }
                    assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE id_pago=" + idPago + " AND estado='PAGADO'"));
                    assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE id_sm=" + idRenovacion
                            + " AND activo AND id_predecesor IS NOT NULL"));
                    assertEquals(0, numero(ds, "SELECT count(*) FROM cambio_cobertura WHERE id_pago=" + idPago
                            + " AND operacion='RECONSTRUCCION'"));
                    assertEquals(validasAntes, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='" + dni + "' AND estado_asistencia='VALIDA'"));
                    assertEquals(9, numero(ds, "SELECT stock FROM producto WHERE id_producto=9701"));
                }
            }
        }
    }

    @Test
    void cambiosDeCoberturaMantienenDependenciaCoherente() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0").load().migrate();
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                var alta = pago(TARDIO, hoy.minusDays(3), hoy.minusDays(3));
                alta.put("confirmacionImpacto", api.enviar(PREVIA, alta, api.admin(), 200).path("token").asText());
                var original = api.enviar("/pagos", alta, api.admin(), 201);
                int idOriginal = numero(ds, "SELECT id_sm FROM detalle_pago WHERE id_pago=" + original.path("idPago").asInt());
                var renovacion = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", TARDIO)
                        .put("idMedioPago", 9701).put("dniEmpleado", "97999999")
                        .put("modalidadInicio", "CONTINUAR").put("idempotencyKey", "f2-cambio-renovacion");
                renovacion.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1);
                renovacion.put("confirmacionImpacto", api.enviar(PREVIA, renovacion, api.admin(), 200).path("token").asText());
                api.enviar("/pagos", renovacion, api.admin(), 201);
                var correccion = JSON.createObjectNode().put("inicio", hoy.minusDays(4).toString()).put("motivo", "Prueba de dependencia");
                api.enviar("/socios/" + TARDIO + "/membresias/" + idOriginal + "/correccion-cobertura/vista-previa",
                        correccion, api.admin(), 409);
                var reemplazo = renovacion.deepCopy().put("modalidadInicio", "HOY").put("idempotencyKey", "f2-cambio-reemplazo");
                reemplazo.remove("confirmacionImpacto");
                reemplazo.put("confirmacionImpacto", api.enviar(PREVIA, reemplazo, api.admin(), 200).path("token").asText());
                var nuevo = api.enviar("/pagos", reemplazo, api.admin(), 201);
                int nuevoId = numero(ds, "SELECT id_sm FROM detalle_pago WHERE id_pago=" + nuevo.path("idPago").asInt());
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm)
                        JOIN pago p USING(id_pago) WHERE p.idempotency_key='f2-cambio-renovacion'
                        AND sm.fecha_inicio=DATE '%s'+30 AND sm.id_predecesor=%d AND sm.dependencia_conocida
                        """.formatted(hoy, nuevoId)));
                assertEquals(1, numero(ds, "SELECT count(*) FROM cambio_cobertura WHERE id_pago="
                        + nuevo.path("idPago").asInt() + " AND dependencia_actualizada AND predecesor_anterior="
                        + idOriginal + " AND predecesor_nuevo=" + nuevoId));
                sql(ds, """
                        INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                        VALUES (9754,'97000002',9701,DATE '%s'+5,DATE '%s'+34,18000,true);
                        INSERT INTO pago(id_pago,dni_socio,dni_empleado,id_mediopago,estado,fecha,monto)
                        VALUES (9754,'97000002','97999999',9701,'PAGADO',DATE '%s',18000);
                        INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) VALUES (9754,1,9754,1,18000)
                        """.formatted(hoy, hoy, hoy));
                var hoyNuevo = reemplazo.deepCopy().put("dniSocio", COMBINADO).put("idempotencyKey", "f2-cambio-historico");
                hoyNuevo.remove("confirmacionImpacto");
                hoyNuevo.put("confirmacionImpacto", api.enviar(PREVIA, hoyNuevo, api.admin(), 200).path("token").asText());
                var hoyPago = api.enviar("/pagos", hoyNuevo, api.admin(), 201);
                assertEquals(1, numero(ds, "SELECT count(*) FROM socio_membresia WHERE id_sm=9754 AND dependencia_conocida AND id_predecesor IS NOT NULL"));
                assertEquals(204, api.mvc().perform(patch("/pagos/" + hoyPago.path("idPago").asInt() + "/anular")
                        .cookie(api.admin())).andReturn().getResponse().getStatus());
                assertEquals(1, numero(ds, """
                        SELECT count(*) FROM socio_membresia WHERE id_sm=9754 AND activo
                        AND fecha_inicio=DATE '%s'+5 AND fecha_hasta=DATE '%s'+34
                        AND NOT dependencia_conocida AND id_predecesor IS NULL
                        """.formatted(hoy, hoy)));
            }
        }
    }

    @Test
    void reproduceLosTresBloqueantes() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            assertEquals(14, Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0")
                    .load().migrate().migrationsExecuted);
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                assertAll(() -> importeAcreditado(ds, api, hoy), () -> anularHueco(ds, api, hoy),
                        () -> asistenciaProtegida(ds, api, hoy), () -> cotizacionDeProductos(ds, api));
            }
            verificarReservaTrasReinicio(sandbox, ds, hoy);
        }
    }

    private void importeAcreditado(DataSource ds, Api api, LocalDate hoy) throws Exception {
        var cobro = hoy.minusDays(2);
        var comando = pago(TARDIO, cobro, null);
        ((ObjectNode) comando.path("detalles").get(0)).put("precioUnitario", 12000);
        var vista = api.enviar(PREVIA, comando, api.admin(), 200);
        comando.put("confirmacionImpacto", vista.path("token").asText());
        var alterado = comando.deepCopy();
        ((ObjectNode) alterado.path("detalles").get(0)).put("precioUnitario", 12001);
        var intento = api.peticion("/pagos", alterado, api.admin()).getResponse();
        assertAll(() -> assertEquals(409, intento.getStatus()), () -> assertEquals(0,
                numero(ds, "SELECT count(*) FROM pago WHERE dni_socio='97000001'")));
        var alta = api.enviar("/pagos", comando, api.admin(), 201);
        var finanzas = api.mvc().perform(get("/finanzas").cookie(api.admin()).param("desde", cobro.toString())
                .param("hasta", cobro.toString())).andReturn();
        assertAll("F1", () -> assertEquals(12000, vista.path("monto").asInt(), "vista previa"),
                () -> assertEquals(12000, alta.path("monto").asInt(), "pago"),
                () -> assertEquals(12000, alta.path("detalles").get(0).path("precioUnitario").asInt(), "detalle"),
                () -> assertTrue(finanzas.getResponse().getContentAsString().matches("(?s).*12000.*97000001.*"), "Finanzas"));
        assertEquals(18000, vista.path("precioCatalogoMembresia").asInt());
        assertEquals(1, numero(ds, """
                SELECT count(*) FROM socio_membresia sm JOIN membresia m USING (id_membresia)
                   JOIN detalle_pago d USING (id_sm) JOIN pago p USING (id_pago) WHERE p.dni_socio='97000001'
                   AND sm.precio=12000 AND m.precio_sugerido=18000 AND sm.cupo_semanal_contratado=2
                """));
        assertEquals(alta.path("idPago"), api.enviar("/pagos", comando, api.admin(), 201).path("idPago"));
        api.enviar("/pagos", alterado, api.admin(), 409);
        sql(ds, "INSERT INTO descuento(id_descuento,nombre,porcentaje,activo) VALUES (9701,'Descuento de prueba',10,true)");
        var descuento = api.enviar(PREVIA, comando.deepCopy().put("idDescuento", 9701), api.admin(), 409);
        assertTrue(descuento.path("message").asText().contains("sin aplicar un descuento adicional"));
        for (var invalido : new String[] {"0", "-1", "12.001", "100000000"}) {
            ((ObjectNode) alterado.path("detalles").get(0)).put("precioUnitario", new java.math.BigDecimal(invalido));
            api.enviar(PREVIA, alterado, api.admin(), 409);
        }
        assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE dni_socio='97000001' AND monto=12000 AND id_descuento IS NULL"));
    }

    private void anularHueco(DataSource ds, Api api, LocalDate hoy) throws Exception {
        var inicio = hoy.minusDays(31);
        var sucesor = hoy.minusDays(1);
        sql(ds, """
                INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES (9751,'97000002',9701,DATE '%1$s',DATE '%1$s'+29,18000,true);
                INSERT INTO pago(id_pago,dni_socio,dni_empleado,id_mediopago,estado,fecha,monto)
                    VALUES (9751,'97000002','97999999',9701,'PAGADO',DATE '%1$s',18000);
                INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) VALUES (9751,1,9751,1,18000);
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                    VALUES ('97000002',(DATE '%1$s'-1+TIME '16:00') AT TIME ZONE 'America/Argentina/Buenos_Aires','PENDIENTE');
                """.formatted(sucesor));
        var comando = pago(COMBINADO, inicio, inicio);
        ((ObjectNode) comando.path("detalles").get(0)).put("precioUnitario", 12000);
        var vista = api.enviar(PREVIA, comando, api.admin(), 200);
        comando.put("confirmacionImpacto", vista.path("token").asText());
        var alta = api.enviar("/pagos", comando, api.admin(), 201);
        int id = alta.path("idPago").asInt();
        assertEquals(12000, alta.path("monto").asInt());
        var validaEnHueco = "SELECT count(*) FROM asistencia WHERE dni='97000002' AND fecha_arg(fecha_hora)=DATE '"
                + sucesor.minusDays(1) + "' AND estado_asistencia='VALIDA'";
        assertEquals(1, numero(ds, validaEnHueco));
        var respuesta = api.mvc().perform(patch("/pagos/" + id + "/anular").cookie(api.admin())).andReturn().getResponse();
        assertEquals(204, respuesta.getStatus(), "F2: " + respuesta.getContentAsString());
        assertEquals(409, api.mvc().perform(patch("/pagos/" + id + "/anular").cookie(api.admin())).andReturn().getResponse().getStatus());
        assertEquals(0, numero(ds, validaEnHueco));
        assertEquals(1, numero(ds, "SELECT count(*) FROM pago WHERE id_pago=" + id + " AND estado='ANULADO' AND monto=12000"));
        assertEquals(1, numero(ds, """
                SELECT count(*) FROM socio_membresia sm JOIN detalle_pago d USING(id_sm) JOIN pago p USING(id_pago)
                WHERE sm.id_sm=9751 AND p.id_pago=9751 AND p.estado='PAGADO' AND p.monto=18000
                  AND sm.activo AND sm.fecha_inicio=DATE '%1$s' AND sm.fecha_hasta=DATE '%1$s'+29 AND sm.precio=18000
                """.formatted(sucesor)));
    }

    private void asistenciaProtegida(DataSource ds, Api api, LocalDate hoy) throws Exception {
        sql(ds, """
                UPDATE socio_membresia SET fecha_inicio=DATE '%1$s'-2, fecha_hasta=DATE '%1$s'+4 WHERE id_sm=9703;
                UPDATE asistencia SET estado_asistencia='VALIDA',id_sm=9703 WHERE dni='97000003';
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                    SELECT '97000003',(DATE '%1$s'-dias+TIME '14:00') AT TIME ZONE 'America/Argentina/Buenos_Aires','PENDIENTE'
                    FROM (VALUES (5),(4)) a(dias);
                """.formatted(hoy));
        var ruta = "/socios/97000003/membresias/9703/correccion-cobertura";
        var comando = JSON.createObjectNode().put("inicio", hoy.minusDays(5).toString()).put("motivo", "Inicio comprobado");
        var previa = api.enviar(ruta + "/vista-previa", comando, api.admin(), 200);
        assertEquals(7, previa.path("duracionDias").asInt());
        assertEquals(1, previa.path("pendientesAtribuibles").asInt());
        comando.put("token", previa.path("token").asText());
        api.enviar(ruta, comando, api.admin(), 204);
        var valida = """
                SELECT count(*) FROM asistencia WHERE dni='97000003' AND fecha_arg(fecha_hora)=DATE '%s'
                  AND estado_asistencia='VALIDA' AND id_sm=9703
                """.formatted(hoy.minusDays(1));
        assertEquals(1, numero(ds, valida));
        var visita = api.mvc().perform(post("/socios/97000003/asistencias").cookie(api.admin())).andReturn().getResponse();
        assertTrue(visita.getStatus() < 300, visita.getContentAsString());
        assertEquals(1, numero(ds, valida), "F3: la nueva visita degradó la válida original");
        assertEquals(2, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000003' AND estado_asistencia='VALIDA'"));
        verificarDisponibilidad(ds, api);
    }

    private void verificarDisponibilidad(DataSource ds, Api api) throws Exception {
        var antes = estadoAsistencias(ds);
        var respuesta = api.mvc().perform(get("/socios/97000003/asistencias-disponibles").cookie(api.admin()))
                .andReturn().getResponse();
        assertEquals(200, respuesta.getStatus());
        assertEquals(0, JSON.readTree(respuesta.getContentAsByteArray()).path("disponibles").asInt());
        assertEquals(antes, estadoAsistencias(ds));
    }

    private String estadoAsistencias(DataSource ds) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("""
                SELECT string_agg(a::text, ',' ORDER BY a.fecha_hora) FROM asistencia a WHERE dni='97000003'
                """)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private void verificarReservaTrasReinicio(PostgresSandbox sandbox, DataSource ds, LocalDate hoy) throws Exception {
        var ejecutor = Executors.newSingleThreadExecutor();
        try {
            ejecutor.submit(() -> {
                try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                    var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                            cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                    verificarDisponibilidad(ds, api);
                    // Simular la visita del día siguiente sin tocar la válida protegida.
                    sql(ds, """
                            UPDATE asistencia SET fecha_hora=(DATE '%1$s'-3+TIME '17:00') AT TIME ZONE 'America/Argentina/Buenos_Aires'
                            WHERE dni='97000003' AND fecha_arg(fecha_hora)=DATE '%1$s' AND estado_asistencia='PENDIENTE'
                            """.formatted(hoy));
                    assertTrue(api.mvc().perform(post("/socios/97000003/asistencias").cookie(api.admin()))
                            .andReturn().getResponse().getStatus() < 300);
                    assertEquals(1, numero(ds, """
                            SELECT count(*) FROM asistencia WHERE dni='97000003'
                              AND estado_asistencia='VALIDA' AND reserva_correccion AND fecha_arg(fecha_hora)=DATE '%s'
                            """.formatted(hoy.minusDays(1))));
                    assertEquals(2, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000003' AND estado_asistencia='VALIDA'"));
                    assertEquals(204, api.mvc().perform(patch("/pagos/9703/anular").cookie(api.admin()))
                            .andReturn().getResponse().getStatus());
                    assertEquals(0, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000003' AND (id_sm IS NOT NULL OR reserva_correccion OR estado_asistencia='VALIDA')"));
                }
                return null;
            }).get(60, TimeUnit.SECONDS);
        } finally {
            ejecutor.shutdownNow();
        }
    }

    private void cotizacionDeProductos(DataSource ds, Api api) throws Exception {
        var comando = JSON.createObjectNode().put("estado", "PAGADO").put("idMedioPago", 9701)
                .put("dniEmpleado", "97999999").put("idempotencyKey", "f5-productos");
        comando.putArray("detalles").addObject().put("idProducto", 9701).put("cantidad", 2);
        api.enviar("/pagos", comando, api.empleado(), 409);
        var vista = api.enviar(PREVIA, comando, api.empleado(), 200);
        assertEquals(2000, vista.path("monto").asInt());
        comando.put("confirmacionImpacto", vista.path("token").asText());
        sql(ds, "UPDATE producto SET precio_sugerido=1100 WHERE id_producto=9701");
        var obsoleta = api.enviar("/pagos", comando, api.empleado(), 409);
        assertEquals(2200, obsoleta.path("impacto").path("monto").asInt());
        assertEquals(9, numero(ds, "SELECT stock FROM producto WHERE id_producto=9701"));
        assertEquals(0, numero(ds, "SELECT count(*) FROM pago WHERE idempotency_key='f5-productos'"));
        comando.put("confirmacionImpacto", obsoleta.path("impacto").path("token").asText());
        var venta = api.enviar("/pagos", comando, api.empleado(), 201);
        assertEquals(2200, venta.path("monto").asInt());
        sql(ds, "UPDATE producto SET precio_sugerido=1200 WHERE id_producto=9701");
        assertEquals(venta, api.enviar("/pagos", comando, api.empleado(), 201));
        assertEquals(7, numero(ds, "SELECT stock FROM producto WHERE id_producto=9701"));
    }
    @Test
    void migraDesdeV13YVerificaLasOperacionesPorHttp() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).baselineOnMigrate(true).baselineVersion("0");
            assertEquals(13, flyway.target("13").load().migrate().migrationsExecuted);
            var hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            assertEquals(1, flyway.target("14").load().migrate().migrationsExecuted);
            assertEquals(5, numero(ds, "SELECT count(*) FROM pago WHERE registrado_en IS NULL AND motivo_registro_tardio IS NULL"));
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                usuarios(contexto);
                var api = new Api(MockMvcBuilders.webAppContextSetup(contexto).apply(springSecurity()).build(),
                        cookie(contexto, ADMIN), cookie(contexto, EMPLEADO));
                comprobarCobros(ds, api, hoy);
                comprobarCorreccion(ds, api, hoy);
                comprobarRollback(ds, api, hoy);
            }
        }
    }

    private void comprobarCobros(DataSource ds, Api api, LocalDate hoy) throws Exception {
        LocalDate cobro = hoy.minusDays(2);
        var tardio = pago(TARDIO, cobro, null);
        api.enviar(PREVIA, tardio, api.empleado(), 403);
        api.enviar("/pagos", tardio, api.empleado(), 403);
        api.enviar(PREVIA, tardio.deepCopy().put("fechaCobro", hoy.plusDays(1).toString()), api.admin(), 409);
        api.enviar(PREVIA, tardio.deepCopy().put("motivoRegistroTardio", " "), api.admin(), 409);
        var soloProducto = tardio.deepCopy();
        soloProducto.putArray("detalles").addObject().put("idProducto", 9701).put("cantidad", 1);
        api.enviar("/pagos", soloProducto, api.admin(), 409);
        api.enviar("/pagos", tardio, api.admin(), 409);
        var previa = api.enviar(PREVIA, tardio, api.admin(), 200);
        assertEquals(hoy.toString(), previa.path("inicio").asText());
        tardio.put("confirmacionImpacto", previa.path("token").asText());
        var comienzo = new CountDownLatch(1);
        var ejecutor = Executors.newFixedThreadPool(2);
        try {
            var primero = ejecutor.submit(() -> { comienzo.await(); return api.enviar("/pagos", tardio, api.admin(), 201); });
            var segundo = ejecutor.submit(() -> { comienzo.await(); return api.enviar("/pagos", tardio, api.admin(), 201); });
            comienzo.countDown();
            var alta = primero.get(18, TimeUnit.SECONDS);
            assertEquals(alta.path("idPago"), segundo.get(18, TimeUnit.SECONDS).path("idPago"));
            assertEquals(cobro.toString(), alta.path("fecha").asText());
            assertEquals(hoy, CoberturaTemporal.fechaComercial(Instant.parse(alta.path("registradoEn").asText())));
            var finanzas = api.mvc().perform(get("/finanzas").cookie(api.admin()).param("desde", cobro.toString())
                    .param("hasta", cobro.toString())).andReturn();
            assertEquals(200, finanzas.getResponse().getStatus());
            assertTrue(finanzas.getResponse().getContentAsString().contains(TARDIO));
        } finally {
            ejecutor.shutdownNow();
        }
        api.enviar("/pagos", tardio.deepCopy().put("referenciaCobro", "otra"), api.admin(), 409);
        assertEquals(1, numero(ds, """
                SELECT count(*) FROM pago WHERE dni_socio='97000001' AND command_fingerprint LIKE 'v3:%'
                  AND command_actor LIKE 'uid:%' AND motivo_registro_tardio='Comprobante verificado' AND referencia_cobro='demo'
                """));
        var mixto = pago(COMBINADO, cobro, cobro);
        String original = instante(ds, COMBINADO);
        var cobertura = api.enviar(PREVIA, mixto, api.admin(), 200);
        assertEquals(cobro.plusDays(29).toString(), cobertura.path("fin").asText());
        assertEquals(1, cobertura.path("pendientesAtribuibles").asInt());
        mixto.put("confirmacionImpacto", cobertura.path("token").asText());
        api.enviar("/pagos", mixto, api.admin(), 201);
        assertEquals(original, instante(ds, COMBINADO));
        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000002' AND id_sm IS NOT NULL AND estado_asistencia='VALIDA'"));
        api.enviar(PREVIA, pago(HISTORIAL, cobro, cobro), api.admin(), 409);
        assertEquals(LocalDate.of(2026, 11, 30), CoberturaTemporal.fechaComercial(Instant.parse("2026-12-01T02:59:59Z")));
        assertEquals(LocalDate.of(2026, 12, 1), CoberturaTemporal.fechaComercial(Instant.parse("2026-12-01T03:00:00Z")));
    }

    private void comprobarCorreccion(DataSource ds, Api api, LocalDate hoy) throws Exception {
        var base = "/socios/" + CORRECCION + "/membresias/9703/correccion-cobertura";
        var comando = JSON.createObjectNode().put("inicio", hoy.minusDays(2).toString()).put("motivo", "Fecha pactada en recibo");
        api.enviar(base + "/vista-previa", comando, api.empleado(), 403);
        api.enviar(base, comando, api.empleado(), 403);
        api.enviar("/socios/" + AMBIGUO + "/membresias/9705/correccion-cobertura/vista-previa", comando, api.admin(), 409);
        for (int id : new int[] {9707, 9708}) {
            assertEquals(204, api.mvc().perform(patch("/pagos/" + id + "/anular").cookie(api.admin()))
                    .andReturn().getResponse().getStatus());
        }
        String original = instante(ds, CORRECCION);
        var previa = api.enviar(base + "/vista-previa", comando, api.admin(), 200);
        assertEquals(30, previa.path("duracionDias").asInt());
        assertTrue(previa.path("cupo").path("deCatalogo").asBoolean());
        comando.put("token", previa.path("token").asText());
        api.enviar(base, comando.deepCopy().put("motivo", "Motivo distinto"), api.admin(), 409);
        api.enviar(base, comando, api.admin(), 204);
        api.enviar(base, comando, api.admin(), 204);
        assertEquals(original, instante(ds, CORRECCION));
        assertEquals(1, numero(ds, """
                SELECT count(*) FROM cambio_cobertura c JOIN pago p USING (id_pago)
                 JOIN socio_membresia sm USING (id_sm)
                 WHERE c.operacion='CORRECCION_RETRO' AND c.actor_admin LIKE 'uid:%'
                   AND c.motivo='Fecha pactada en recibo' AND c.id_sm=9703 AND c.id_pago=9703
                   AND c.inicio_anterior <> c.inicio_nuevo AND c.fin_nuevo=sm.fecha_hasta
                   AND c.registrado_en IS NOT NULL AND sm.duracion_contratada IS NULL
                   AND p.estado='PAGADO' AND p.monto=18000 AND sm.precio=18000
                   AND sm.fecha_hasta-sm.fecha_inicio=29
                """));
        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE id_sm=9703 AND estado_asistencia='VALIDA'"));
        assertEquals(2, numero(ds, "SELECT count(*) FROM pago WHERE id_pago IN (9707,9708) AND estado='ANULADO'"));
        assertEquals(9, numero(ds, "SELECT stock FROM producto WHERE id_producto=9701"));

        var nueva = comando.deepCopy().put("inicio", hoy.minusDays(3).toString()).put("motivo", "Segundo comprobante");
        nueva.remove("token");
        var vista = api.enviar(base + "/vista-previa", nueva, api.admin(), 200);
        sql(ds, """
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                VALUES ('97000003', (DATE '%s' + TIME '18:00') AT TIME ZONE 'America/Argentina/Buenos_Aires', 'PENDIENTE')
                """.formatted(hoy.minusDays(3)));
        nueva.put("token", vista.path("token").asText());
        api.enviar(base, nueva, api.admin(), 409);
        nueva.remove("token");
        nueva.put("token", api.enviar(base + "/vista-previa", nueva, api.admin(), 200).path("token").asText());
        sql(ds, """
                ALTER TABLE socio_membresia ADD CONSTRAINT falla_fecha_demo
                CHECK (id_sm<>9703 OR fecha_inicio >= DATE '%s')
                """.formatted(hoy.minusDays(2)));
        assertTrue(api.peticion(base, nueva, api.admin()).getResponse().getStatus() >= 400);
        assertEquals(1, numero(ds, "SELECT count(*) FROM cambio_cobertura WHERE id_sm=9703"));
        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000003' AND estado_asistencia='PENDIENTE'"));
    }

    private void comprobarRollback(DataSource ds, Api api, LocalDate hoy) throws Exception {
        var comando = pago(TRANSACCION, hoy.minusDays(2), hoy.minusDays(2));
        var previa = api.enviar(PREVIA, comando, api.admin(), 200);
        comando.put("confirmacionImpacto", previa.path("token").asText());
        sql(ds, "ALTER TABLE asistencia ADD CONSTRAINT falla_demo CHECK (dni <> '97000006' OR estado_asistencia <> 'VALIDA')");
        var respuesta = api.peticion("/pagos", comando, api.admin());
        assertTrue(respuesta.getResponse().getStatus() >= 400);
        assertEquals(0, numero(ds, "SELECT count(*) FROM pago WHERE dni_socio='97000006'"));
        assertEquals(0, numero(ds, "SELECT count(*) FROM socio_membresia WHERE dni_socio='97000006'"));
        assertEquals(1, numero(ds, "SELECT count(*) FROM asistencia WHERE dni='97000006' AND estado_asistencia='PENDIENTE'"));
    }

    private ObjectNode pago(String dni, LocalDate fechaCobro, LocalDate inicio) {
        var pago = JSON.createObjectNode().put("estado", "PAGADO").put("dniSocio", dni).put("idMedioPago", 9701)
                .put("dniEmpleado", "97999999").put("fechaCobro", fechaCobro.toString())
                .put("motivoRegistroTardio", "Comprobante verificado").put("referenciaCobro", "demo")
                .put("idempotencyKey", "h3-prueba-" + dni);
        pago.putArray("detalles").addObject().put("idMembresia", 9701).put("cantidad", 1).put("precioUnitario", 18000);
        if (inicio == null) pago.put("modalidadInicio", "HOY");
        else pago.put("modalidadInicio", "PERSONALIZADA").put("fechaInicioMembresia", inicio.toString());
        return pago;
    }

    private String instante(DataSource ds, String dni) throws Exception {
        try (var c = ds.getConnection(); var p = c.prepareStatement("SELECT fecha_hora::text FROM asistencia WHERE dni=?")) {
            p.setString(1, dni);
            try (var r = p.executeQuery()) {
                assertTrue(r.next());
                return r.getString(1);
            }
        }
    }

    private int numero(DataSource ds, String consulta) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery(consulta)) {
            assertTrue(r.next());
            return r.getInt(1);
        }
    }

    private Cookie cookie(ApplicationContext contexto, String user) {
        return new Cookie("jwt", contexto.getBean(JwtService.class)
                .generarToken(contexto.getBean(UserDetailsService.class).loadUserByUsername(user)));
    }

    private record Api(MockMvc mvc, Cookie admin, Cookie empleado) {
        MvcResult peticion(String ruta, ObjectNode comando, Cookie autenticacion) throws Exception {
            return mvc.perform(post(ruta).cookie(autenticacion).contentType(MediaType.APPLICATION_JSON)
                    .content(comando.toString())).andReturn();
        }

        JsonNode enviar(String ruta, ObjectNode comando, Cookie autenticacion, int estado) throws Exception {
            var respuesta = peticion(ruta, comando, autenticacion).getResponse();
            assertEquals(estado, respuesta.getStatus(), ruta + " " + respuesta.getContentAsString());
            return JSON.readTree(respuesta.getContentAsByteArray());
        }
    }
}
