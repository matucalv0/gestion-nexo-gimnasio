package com.nexo.gestion.testguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.entity.EstadoPago;
import com.nexo.gestion.entity.Rol;
import com.nexo.gestion.entity.Usuario;
import com.nexo.gestion.exceptions.ConfirmacionCoberturaException;
import com.nexo.gestion.repository.UsuarioRepository;
import com.nexo.gestion.security.JwtService;
import com.nexo.gestion.services.PagoService;
import jakarta.servlet.http.Cookie;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

class MembresiasFrontendTest {
    private static final String A = "93000001";
    private static final String B = "93000002";
    private static final String C = "93000003";
    private static final String D = "93000004";
    private static final String E = "93000005";

    @Test
    void navegadorUsaLosFlujosRealesSobrePostgresProtegido() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            assertEquals(14, Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate().migrationsExecuted);
            LocalDate hoy = CoberturaTemporal.hoy();
            sembrar(ds, hoy);
            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var pagos = context.getBean(PagoService.class);
                alta(pagos, A);
                int duplicado = alta(pagos, A);
                int legitimo = alta(pagos, A);
                for (int i = 0; i < 3; i++) alta(pagos, C);
                var admin = new Usuario("review-n14");
                admin.setRol(Rol.ADMIN);
                admin.setPassword("synthetic");
                context.getBean(UsuarioRepository.class).save(admin);
                var principal = context.getBean(UserDetailsService.class).loadUserByUsername("review-n14");
                var jwt = context.getBean(JwtService.class).generarToken(principal);
                var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
                navegador(mvc, jwt, pagos, ds, hoy, Map.of("hoy", hoy.toString(), "fechaC", hoy.plusDays(5).toString(),
                        "duplicado", duplicado, "retro", true));
                verificar(ds, hoy, duplicado, legitimo);
                verificarCorreccionRecuperadaYVentaCotizada(ds);
                importeObsoletoNoRegistraElPago(ds, pagos);
            }
        }
    }

    private static void verificarCorreccionRecuperadaYVentaCotizada(DataSource ds) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("""
                SELECT (SELECT count(*) FROM cambio_cobertura WHERE id_sm=9703 AND operacion='CORRECCION_RETRO'),
                       (SELECT count(*) FROM pago p JOIN detalle_pago d USING(id_pago)
                          WHERE d.id_producto=9701 AND p.monto=1100 AND p.estado='PAGADO'),
                       (SELECT stock FROM producto WHERE id_producto=9701)
                """)) {
            assertTrue(r.next());
            assertEquals(1, r.getInt(1));
            assertEquals(1, r.getInt(2));
            assertEquals(8, r.getInt(3));
        }
    }

    private static void sembrar(DataSource ds, LocalDate hoy) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9301,'synthetic')");
            s.executeUpdate("""
                    INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto,activo)
                    VALUES ('93999999','synthetic','93999999','employee14@example.invalid','2000-01-01',9301,true)
                    """);
            s.executeUpdate("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9301,'synthetic')");
            s.executeUpdate("""
                    INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,version)
                    VALUES (9301,'Producto de prueba',10,5,0)
                    """);
            s.executeUpdate("""
                    INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
                    VALUES (9301,'Plan experimental',30,200,true,'FUNCIONAL',2),
                           (9302,'Plan de un día',1,200,true,'FUNCIONAL',NULL)
                    """);
            for (String dni : List.of(A, B, C, D, E, "93000006")) {
                s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) VALUES ('"
                        + dni + "','Socio de prueba','" + dni + "','" + dni + "@example.invalid','2000-01-01',false)");
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES (9390,'93000005',9301,?,?,200,true)
                    """)) {
                q.setObject(1, hoy.plusDays(5));
                q.setObject(2, hoy.plusDays(34));
                q.executeUpdate();
            }
            s.executeUpdate("""
                    INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto)
                    VALUES (9390,'PAGADO','93000005','93999999',9301,200)
                    """);
            s.executeUpdate("""
                    INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) VALUES (9390,1,9390,1,200)
                    """);
            try (var q = c.prepareStatement("""
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES (9391,'93000005',9301,?,?,200,true)
                    """)) {
                q.setObject(1, hoy.plusDays(35));
                q.setObject(2, hoy.plusDays(64));
                q.executeUpdate();
            }
            s.executeUpdate("""
                    INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto)
                    VALUES (9391,'PAGADO','93000005','93999999',9301,200);
                    INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) VALUES (9391,1,9391,1,200)
                    """);
            try (var q = c.prepareStatement("""
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    SELECT '93000001',9301,CAST(? AS date)-n*30-30,CAST(? AS date)-n*30-1,200,true
                    FROM generate_series(1, 9) n
                    """)) {
                q.setObject(1, hoy);
                q.setObject(2, hoy);
                q.executeUpdate();
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) VALUES
                    ('93000006', (CAST(? AS date) + TIME '02:59') AT TIME ZONE 'UTC', 'PENDIENTE'),
                    ('93000006', (CAST(? AS date) + TIME '03:01') AT TIME ZONE 'UTC', 'VALIDA')
                    """)) {
                q.setObject(1, hoy);
                q.setObject(2, hoy);
                q.executeUpdate();
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES ('93000004',9302,?,?,200,true)
                    """)) {
                q.setObject(1, hoy);
                q.setObject(2, hoy);
                q.executeUpdate();
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    VALUES ('93000002',9301,?,?,125,true)
                    """)) {
                q.setObject(1, hoy.plusDays(5));
                q.setObject(2, hoy.plusDays(12));
                q.executeUpdate();
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                    VALUES ('93000002', cast(? as date) + interval '15 hours','PENDIENTE')
                    """)) {
                q.setObject(1, hoy);
                q.executeUpdate();
            }
        }
    }

    private static int alta(PagoService pagos, String dni) {
        return pagos.crearPago(new PagoCreateDTO(EstadoPago.PAGADO, dni, 9301, "93999999",
                List.of(new DetallePagoCreateDTO(1, null, null, null, 9301)))).idPago();
    }

    private static void importeObsoletoNoRegistraElPago(DataSource ds, PagoService pagos) throws Exception {
        var mixto = new PagoCreateDTO(EstadoPago.PAGADO, "93000006", 9301, "93999999",
                List.of(new DetallePagoCreateDTO(1, null, 9301, null, null),
                        new DetallePagoCreateDTO(1, null, null, null, 9301)));
        var previo = pagos.previsualizarCobertura(mixto);
        assertEquals(0, new BigDecimal("210").compareTo(previo.monto()));
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("UPDATE producto SET precio_sugerido = 11 WHERE id_producto = 9301");
        }
        mixto.setConfirmacionImpacto(previo.token());
        var cambio = assertThrows(ConfirmacionCoberturaException.class, () -> pagos.crearPago(mixto)).impacto();
        assertEquals(0, new BigDecimal("211").compareTo(cambio.monto()));
        assertEquals(previo.inicio(), cambio.inicio());
        assertEquals(previo.fin(), cambio.fin());
        try (var c = ds.getConnection(); var s = c.createStatement();
             var r = s.executeQuery("""
                     SELECT (SELECT count(*) FROM pago WHERE dni_socio = '93000006'),
                            (SELECT stock FROM producto WHERE id_producto = 9301)
                     """)) {
            assertTrue(r.next());
            assertEquals(0, r.getInt(1));
            assertEquals(6, r.getInt(2));
        }
    }

    private static void navegador(MockMvc mvc, String jwt, PagoService pagos, DataSource ds, LocalDate hoy,
                                   Map<String, ?> fixture) throws Exception {
        var mapper = new ObjectMapper();
        String argumentos = java.util.Base64.getUrlEncoder().encodeToString(mapper.writeValueAsBytes(fixture));
        var process = new ProcessBuilder("node", "src/test/js/membresias-browser.mjs", argumentos)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var input = process.inputReader(StandardCharsets.UTF_8);
             var output = process.outputWriter(StandardCharsets.UTF_8)) {
            for (String line; (line = input.readLine()) != null; ) {
                var call = mapper.readTree(line);
                if (call.has("done")) {
                    assertEquals(0, process.waitFor());
                    return;
                }
                Map<String, ?> respuesta;
                if (call.has("sembrarRetro")) {
                    FixturesRetroactivos.sembrar(ds, hoy);
                    respuesta = Map.of("status", 200, "body", "");
                } else if (call.has("precioProductosF5")) {
                    int precio = call.get("precioProductosF5").asInt();
                    assertTrue(precio == 1100 || precio == 1200);
                    FixturesRetroactivos.sql(ds, "UPDATE producto SET precio_sugerido=" + precio + " WHERE id_producto=9701");
                    respuesta = Map.of("status", 200, "body", "");
                } else if (call.has("competidor")) {
                    alta(pagos, C);
                    respuesta = Map.of("status", 200, "body", "");
                } else if (call.has("ventaStock")) {
                    var venta = new PagoCreateDTO(EstadoPago.PAGADO, null, 9301, "93999999",
                            List.of(new DetallePagoCreateDTO(1, null, 9301, null, null)));
                    venta.setConfirmacionImpacto(pagos.previsualizarCobertura(venta).token());
                    pagos.crearPago(venta);
                    respuesta = Map.of("status", 200, "body", "");
                } else {
                    String method = call.get("method").asText();
                    URI uri = URI.create(call.get("path").asText());
                    assertFalse(uri.isAbsolute());
                    assertNull(uri.getAuthority());
                    String path = uri.getPath();
                    boolean permitido = switch (method) {
                        case "GET" -> path.matches("/(membresias|productos|empleados|mediosdepago|descuentos/activos|dashboard|asistencias|socios|actuator/health)")
                                || path.equals("/pagos/capacidades")
                                || path.equals("/productos/9301")
                                || path.matches("/(finanzas|asistencias/estadisticas|pagos/\\d+)(/[a-z-]+)*")
                                 || path.matches("/socios/(9300000[123456](/[a-z-]+)?|9700000[123](/[a-z-]+)?|inactivos|search)")
                                 || path.matches("/socios/9300000[12345]/membresias/\\d+/reprogramacion/vista-previa")
                                 || path.equals("/socios/97000003/membresias/9703/reprogramacion/vista-previa");
                        case "POST" -> path.equals("/pagos") || path.equals("/pagos/vista-previa-cobertura")
                                || path.equals("/socios/93000005/membresias/9390/reprogramacion")
                                || path.matches("/socios/97000003/membresias/9703/correccion-cobertura(/vista-previa)?");
                        case "DELETE" -> path.equals("/pagos/" + fixture.get("duplicado"));
                        case "PATCH" -> path.matches("/pagos/\\d+/anular") || path.equals("/productos/9301")
                                || path.equals("/socios/" + D);
                        default -> false;
                    };
                    assertTrue(permitido, method + " " + uri);
                    var req = request(HttpMethod.valueOf(method), uri).cookie(new Cookie("jwt", jwt));
                    if (call.has("body")) {
                        String body = call.get("body").asText();
                        if (method.equals("POST") && path.startsWith("/pagos")) {
                            var comando = mapper.readTree(body);
                            String socio = comando.path("dniSocio").asText();
                            assertTrue(List.of(A, B, C, D, "97000001", "97000002").contains(socio)
                                    || (path.equals("/pagos/vista-previa-cobertura") && socio.equals("93000006"))
                                    || (comando.path("dniSocio").isNull() && comando.path("detalles").size() == 1
                                        && comando.path("detalles").get(0).path("idProducto").asInt() == 9701));
                        }
                        req.contentType("application/json").content(body);
                    }
                    var res = mvc.perform(req).andReturn().getResponse();
                    respuesta = Map.of("status", res.getStatus(), "body", res.getContentAsString(StandardCharsets.UTF_8));
                }
                output.write(mapper.writeValueAsString(respuesta));
                output.newLine();
                output.flush();
            }
            fail("El navegador no completó los escenarios; salida=" + process.waitFor());
        } finally {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }

    private static void verificar(DataSource ds, LocalDate hoy, int duplicado, int legitimo) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            try (var r = s.executeQuery("""
                    SELECT p.estado,sm.fecha_inicio,sm.inicio_contratado FROM pago p JOIN detalle_pago d USING(id_pago)
                    JOIN socio_membresia sm USING(id_sm) WHERE p.id_pago=
                    """ + legitimo)) {
                assertTrue(r.next());
                assertEquals("PAGADO", r.getString(1));
                assertEquals(hoy.plusDays(30), r.getObject(2, LocalDate.class));
                assertEquals(hoy.plusDays(60), r.getObject(3, LocalDate.class));
            }
            try (var r = s.executeQuery("SELECT estado FROM pago WHERE id_pago=" + duplicado)) {
                assertTrue(r.next());
                assertEquals("ELIMINADO", r.getString(1));
            }
            try (var r = s.executeQuery("""
                    SELECT (SELECT count(*) FROM pago WHERE dni_socio='93000002' AND command_fingerprint LIKE 'v2:%'),
                           (SELECT count(*) FROM pago WHERE dni_socio='93000003' AND estado='PAGADO'),
                           (SELECT count(*) FROM asistencia WHERE dni='93000002' AND estado_asistencia='VALIDA' AND id_sm IS NOT NULL)
                    """)) {
                assertTrue(r.next());
                assertEquals(2, r.getInt(1));
                assertEquals(5, r.getInt(2));
                assertEquals(1, r.getInt(3));
            }
            try (var r = s.executeQuery("""
                    SELECT count(*), count(DISTINCT d.id_sm), count(DISTINCT p.idempotency_key)
                    FROM pago p JOIN detalle_pago d USING(id_pago)
                    WHERE p.dni_socio='93000004' AND p.estado='PAGADO'
                    """)) {
                assertTrue(r.next());
                assertEquals(2, r.getInt(1));
                assertEquals(2, r.getInt(2));
                assertEquals(2, r.getInt(3));
            }
            try (var r = s.executeQuery("""
                    SELECT fecha_inicio,fecha_hasta FROM socio_membresia
                    WHERE dni_socio='93000003' AND modalidad_inicio='PERSONALIZADA'
                    """)) {
                assertTrue(r.next());
                assertEquals(hoy.plusDays(5), r.getObject(1, LocalDate.class));
                assertEquals(hoy.plusDays(34), r.getObject(2, LocalDate.class));
                assertFalse(r.next());
            }
            try (var r = s.executeQuery("""
                    SELECT p.monto,sm.id_sm,sm.fecha_inicio,sm.inicio_contratado
                    FROM pago p JOIN detalle_pago d USING(id_pago) JOIN socio_membresia sm USING(id_sm)
                    WHERE p.dni_socio='93000005' ORDER BY sm.fecha_inicio
                    """)) {
                assertTrue(r.next());
                assertEquals(200, r.getInt(1));
                assertEquals(9390, r.getInt(2));
                assertEquals(hoy, r.getObject(3, LocalDate.class));
                assertNull(r.getObject(4));
                assertTrue(r.next());
                assertEquals(200, r.getInt(1));
                assertEquals(9391, r.getInt(2));
                assertEquals(hoy.plusDays(30), r.getObject(3, LocalDate.class));
                assertNull(r.getObject(4));
                assertFalse(r.next());
            }
        }
    }
}
