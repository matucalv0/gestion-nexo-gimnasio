package com.nexo.gestion.testguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.gestion.controller.*;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.entity.EstadoPago;
import com.nexo.gestion.exceptions.GlobalExceptionHandler;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import com.nexo.gestion.security.NexoUserDetails;
import com.nexo.gestion.services.EmailService;
import com.nexo.gestion.services.MembresiaNotificacionJob;
import com.nexo.gestion.services.MembresiaService;
import com.nexo.gestion.services.PagoService;
import com.nexo.gestion.services.ProductoService;
import com.nexo.gestion.services.RutinaService;
import com.nexo.gestion.services.SocioService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.*;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IntegridadN2PostgresTest {
    @Test
    void integridadDesdeV12() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var jdbc = new JdbcTemplate(sandbox.dataSource());
            var flyway = Flyway.configure().dataSource(sandbox.dataSource()).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0");
            assertEquals(12, flyway.target("12").load().migrate().migrationsExecuted);
            LocalDate hoy = CoberturaTemporal.hoy();
            sembrar(jdbc, hoy);
            assertEquals(1, flyway.target("13").load().migrate().migrationsExecuted);
            var vigente = flyway.target("14").load();
            assertEquals(1, vigente.migrate().migrationsExecuted);
            assertTrue(vigente.validateWithResult().validationSuccessful);
            try (var contexto = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                assertAll(
                        () -> stock(contexto, jdbc),
                        () -> ediciones(contexto, jdbc),
                        () -> cobertura(contexto, jdbc),
                        () -> rechazarEdicionDeDniReutilizado(contexto, jdbc),
                        () -> rechazarFraccionesYConservarReplay(contexto, jdbc),
                        () -> cantidadMembresia(contexto, jdbc),
                        () -> notificaciones(contexto));
            }
        }
    }

    private void stock(ApplicationContext contexto, JdbcTemplate db) throws Exception {
        var pagos = contexto.getBean(PagoService.class);
        var mvc = mvc(new ProductoController(contexto.getBean(ProductoService.class)), new PagoController(pagos));
        String ajuste = """
                {"nombre":"N2-A","precioSugerido":10,"stock":7,"version":0}
                """;
        var idPago = new CompletableFuture<Integer>();
        var ejecutor = Executors.newFixedThreadPool(2);
        try {
            cruzar(contexto, ejecutor,
                    () -> idPago.complete(ventaProductos(pagos, producto(81, 1)).idPago()),
                    () -> mvc.perform(patch("/productos/81").contentType("application/json").content(ajuste))
                            .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Volvé a cargar"))));
            int pago = idPago.join();
            assertEquals(0, stock(db, 81));
            int pagosPrevios = contar(db, "pago");
            // El reverso tiene el producto bloqueado hasta confirmar; la venta debe leer el stock repuesto.
            cruzar(contexto, ejecutor, () -> { pagos.anularPago(pago); return null; },
                    () -> ventaProductos(pagos, producto(81, 1)));
            assertEquals(0, stock(db, 81));
            assertEquals("ANULADO", db.queryForObject("SELECT estado FROM pago WHERE id_pago=?", String.class, pago));
            assertEquals(pagosPrevios + 1, contar(db, "pago"));

            // Órdenes opuestos en el comando, orden común de adquisición en PostgreSQL.
            cruzar(contexto, ejecutor, () -> ventaProductos(pagos, producto(83, 1), producto(82, 1)),
                    () -> ventaProductos(pagos, producto(82, 1), producto(83, 1)));
            assertEquals(1, stock(db, 82));
            assertEquals(1, stock(db, 83));

            int antes = contar(db, "pago");
            int detalles = contar(db, "detalle_pago");
            int contratos = contar(db, "socio_membresia");
            cruzar(contexto, ejecutor, () -> ventaProductos(pagos, producto(82, 1)),
                    () -> assertThrows(IllegalStateException.class,
                            () -> pagos.crearPago(venta("81000003",
                                    new DetallePagoCreateDTO(1, null, null, null, 81),
                                    producto(83, 1), producto(82, 1)))));
            assertEquals(0, stock(db, 82));
            assertEquals(1, stock(db, 83));
            assertEquals(antes + 1, contar(db, "pago"));
            assertEquals(detalles + 1, contar(db, "detalle_pago"));
            assertEquals(contratos, contar(db, "socio_membresia"));

            String version = db.queryForObject("SELECT version::text FROM producto WHERE id_producto=81", String.class);
            cruzar(contexto, ejecutor,
                    () -> mvc.perform(patch("/productos/81").contentType("application/json")
                                    .content(ajuste.replace("\"version\":0", "\"version\":" + version)))
                            .andExpect(status().isOk()).andExpect(jsonPath("$.stock").value(7)),
                    () -> ventaProductos(pagos, producto(81, 1)));
            assertEquals(6, stock(db, 81));
        } finally {
            ejecutor.shutdownNow();
        }
        mvc.perform(patch("/productos/81").contentType("application/json").content(ajuste.replace("\"stock\":7", "\"stock\":-1")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/productos").contentType("application/json")
                        .content("{\"nombre\":\"Negativo\",\"precioSugerido\":10,\"stock\":-1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/productos/81").contentType("application/json")
                        .content("{\"nombre\":\"N2-A\",\"precioSugerido\":10,\"stock\":7}"))
                .andExpect(status().isConflict());
        assertEquals(6, stock(db, 81));

        int mixta = ventaProductos(pagos, producto(83, 1), producto(81, 1)).idPago();
        int version = db.queryForObject("SELECT version FROM producto WHERE id_producto=81", Integer.class);
        mvc.perform(patch("/productos/81").contentType("application/json")
                        .content(ajuste.replace("\"version\":0", "\"version\":" + version)
                                .replace("\"stock\":7", "\"stock\":2147483647")))
                .andExpect(status().isOk());
        mvc.perform(patch("/pagos/" + mixta + "/anular")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("máximo permitido")));
        assertEquals(Integer.MAX_VALUE, stock(db, 81));
        assertEquals(0, stock(db, 83));
        assertEquals("PAGADO", db.queryForObject("SELECT estado FROM pago WHERE id_pago=?", String.class, mixta));
    }

    private void ediciones(ApplicationContext contexto, JdbcTemplate db) throws Exception {
        var mvc = mvc(new SocioController(contexto.getBean(SocioService.class)),
                new MembresiaController(contexto.getBean(MembresiaService.class)),
                contexto.getBean(DescuentoController.class));
        String identidad = db.queryForObject("SELECT identidad_cobertura::text FROM socio WHERE dni='81000002'", String.class);
        for (var caso : List.of(
                List.of("/socios/81000002",
                        edicionSocio("81000002", "Cambio socio", "n2-2@example.invalid", "81000002", 0, identidad),
                        edicionSocio("81000002", "Socio obsoleto", "n2-2@example.invalid", "81000002", 0, identidad),
                        "SELECT nombre FROM socio WHERE dni='81000002'", "Cambio socio"),
                List.of("/membresias/81", "{\"nombre\":\"Cambio plan\",\"version\":0}",
                        "{\"nombre\":\"Plan obsoleto\",\"version\":0}", "SELECT nombre FROM membresia WHERE id_membresia=81", "Cambio plan"),
                List.of("/descuentos/81", "{\"nombre\":\"Cambio descuento\",\"porcentaje\":10,\"version\":0}",
                        "{\"nombre\":\"Descuento obsoleto\",\"porcentaje\":20,\"version\":0}",
                        "SELECT nombre FROM descuento WHERE id_descuento=81", "Cambio descuento"))) {
            String ruta = caso.get(0);
            var metodo = ruta.startsWith("/descuentos") ? org.springframework.http.HttpMethod.PUT : org.springframework.http.HttpMethod.PATCH;
            var ejecutor = Executors.newFixedThreadPool(2);
            try {
                cruzar(contexto, ejecutor,
                        () -> mvc.perform(request(metodo, ruta).contentType("application/json").content(caso.get(1)))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1)),
                        () -> mvc.perform(request(metodo, ruta).contentType("application/json").content(caso.get(2)))
                                .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Volvé a cargar"))));
            } finally {
                ejecutor.shutdownNow();
            }
            assertEquals(caso.get(4), db.queryForObject(caso.get(3), String.class));
        }
        String cambioDni = edicionSocio("81000022", "Cambio socio", "n2-2@example.invalid", "81000002", 1, identidad);
        mvc.perform(patch("/socios/81000002").contentType("application/json").content(cambioDni))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.dni").value("81000022"));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM socio_membresia WHERE dni_socio='81000022'", Integer.class));
        String restaurarDni = edicionSocio("81000002", "Cambio socio", "n2-2@example.invalid", "81000002", 2, identidad);
        mvc.perform(patch("/socios/81000022").contentType("application/json").content(restaurarDni))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3));
    }

    private void rechazarEdicionDeDniReutilizado(ApplicationContext contexto, JdbcTemplate db) throws Exception {
        var mvc = mvc(new SocioController(contexto.getBean(SocioService.class)));
        var mapper = contexto.getBean(ObjectMapper.class);
        String original = "81000001";
        String nuevo = "81000011";
        var lectura = mvc.perform(get("/socios/" + original)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.identidadCobertura").isString())
                .andReturn().getResponse().getContentAsString();
        String identidadOriginal = mapper.readTree(lectura).get("identidadCobertura").asText();
        mvc.perform(patch("/socios/" + original).contentType("application/json")
                        .content(edicionSocio(nuevo, "Socio Original", "n2-1@example.invalid", original, 0, identidadOriginal)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.identidadCobertura").value(identidadOriginal));
        mvc.perform(post("/socios").contentType("application/json").content("""
                {"nombre":"Otro Socio","dni":"81000001","email":"otro@example.invalid",
                 "telefono":"81111111","fechaNacimiento":"2000-01-01"}
                """)).andExpect(status().isCreated());
        assertEquals(nuevo, db.queryForObject("SELECT dni_socio FROM rutina WHERE id_rutina=82", String.class));
        assertEquals(0, db.queryForObject("SELECT version FROM socio WHERE dni=?", Integer.class, original));
        assertNotEquals(identidadOriginal,
                db.queryForObject("SELECT identidad_cobertura::text FROM socio WHERE dni=?", String.class, original));

        String consulta = "SELECT row_to_json(s)::text FROM socio s WHERE dni IN (?, ?) ORDER BY dni";
        var antes = db.queryForList(consulta, String.class, original, nuevo);
        var obsoleta = edicionSocio(original, "Sobrescrito", "reemplazo@example.invalid", "82222222", 0, identidadOriginal);
        for (String comando : List.of(obsoleta, obsoleta.replace(",\"identidadCobertura\":\"" + identidadOriginal + "\"", ""))) {
            mvc.perform(patch("/socios/" + original).contentType("application/json").content(comando))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("Volvé a cargar")));
            assertEquals(antes, db.queryForList(consulta, String.class, original, nuevo));
        }
    }

    private static String edicionSocio(String dni, String nombre, String email, String telefono, int version, String identidad) {
        return """
                {"nombre":"%s","nuevoDni":"%s","email":"%s","telefono":"%s","version":%d,"identidadCobertura":"%s"}
                """.formatted(nombre, dni, email, telefono, version, identidad);
    }

    private void rechazarFraccionesYConservarReplay(ApplicationContext contexto, JdbcTemplate db) throws Exception {
        var mapper = contexto.getBean(ObjectMapper.class);
        var mvc = MockMvcBuilders.standaloneSetup(new PagoController(contexto.getBean(PagoService.class)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String comando = """
                {"estado":"PAGADO","dniSocio":"81000003","dniEmpleado":"81999999","idMedioPago":81,
                 "detalles":[{"idProducto":84,"cantidad":%s},{"idMembresia":81,"cantidad":%s}]}
                """;
        int pagos = contar(db, "pago");
        int detalles = contar(db, "detalle_pago");
        int contratos = contar(db, "socio_membresia");
        int stock = stock(db, 84);
        for (String ruta : List.of("/pagos/vista-previa-cobertura", "/pagos")) {
            for (String fraccionario : List.of(comando.formatted("1", "1.5"), comando.formatted("2.5", "1"))) {
                mvc.perform(post(ruta).contentType("application/json").content(fraccionario))
                        .andExpect(status().isBadRequest());
            }
        }
        assertEquals(pagos, contar(db, "pago"));
        assertEquals(detalles, contar(db, "detalle_pago"));
        assertEquals(contratos, contar(db, "socio_membresia"));
        assertEquals(stock, stock(db, 84));

        var roles = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));
        var operador = new NexoUserDetails(413L, "synthetic", "unused", true, roles);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(operador, null, roles));
        try {
            mvc.perform(post("/pagos/vista-previa-cobertura").contentType("application/json")
                    .content(comando.formatted("2", "1"))).andExpect(status().isOk());
            String clave = "\"idempotencyKey\":\"n2-review-valido\",";
            var alta = mvc.perform(post("/pagos").contentType("application/json")
                            .content(comando.formatted("2", "1").replace("\"estado\"", clave + "\"estado\"")))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            int id = mapper.readTree(alta).get("idPago").asInt();
            mvc.perform(post("/pagos").contentType("application/json")
                            .content(comando.formatted("2.0", "1.0").replace("\"estado\"", clave + "\"estado\"")))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.idPago").value(id));
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertEquals(pagos + 1, contar(db, "pago"));
        assertEquals(detalles + 2, contar(db, "detalle_pago"));
        assertEquals(contratos + 1, contar(db, "socio_membresia"));
        assertEquals(stock - 2, stock(db, 84));
    }

    private void cantidadMembresia(ApplicationContext contexto, JdbcTemplate db) throws Exception {
        var pagos = contexto.getBean(PagoService.class);
        var mvc = mvc(new PagoController(pagos));
        int pagosAntes = contar(db, "pago");
        int contratosAntes = contar(db, "socio_membresia");
        int stockAntes = stock(db, 83);
        String comando = """
                {"estado":"PAGADO","dniSocio":"81000003","dniEmpleado":"81999999","idMedioPago":81,
                 "detalles":[{"idProducto":83,"cantidad":1},{"idMembresia":81,"cantidad":2}]}
                """;
        for (String ruta : List.of("/pagos", "/pagos/vista-previa-cobertura")) {
            mvc.perform(post(ruta).contentType("application/json").content(comando))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.message", containsString("una sola membresía")));
        }
        assertEquals(pagosAntes, contar(db, "pago"));
        assertEquals(contratosAntes, contar(db, "socio_membresia"));
        assertEquals(stockAntes, stock(db, 83));
        for (int i = 0; i < 2; i++) {
            pagos.crearPago(venta("81000003", new DetallePagoCreateDTO(1, null, null, null, 81)));
        }
        assertEquals(contratosAntes + 2, contar(db, "socio_membresia"));
    }

    private void cobertura(ApplicationContext contexto, JdbcTemplate db) {
        var socios = contexto.getBean(SocioService.class);
        var sinCobertura = socios.buscarSocioPorDni("81000001");
        assertFalse(sinCobertura.tieneMembresiaVigente());
        assertTrue(sinCobertura.contratacionesFuturas().isEmpty());
        var futura = socios.buscarSocioPorDni("81000002");
        assertFalse(futura.tieneMembresiaVigente());
        assertEquals(1, futura.contratacionesFuturas().size());
        var vigente = socios.buscarSocioPorDni("81000004");
        assertTrue(vigente.tieneMembresiaVigente());
        var rutinas = contexto.getBean(RutinaService.class).obtenerSociosConRutina(81);
        assertEquals(3, rutinas.size());
        assertEquals(List.of("81000004"), rutinas.stream().filter(s -> s.activo() && s.tieneMembresiaVigente())
                .map(s -> s.dni()).toList());
        assertEquals(4, db.queryForObject("SELECT count(*) FROM socio WHERE activo IS NULL", Integer.class));
        socios.bajaSocio("81000002");
        assertTrue(socios.buscarSocioPorDni("81000002").contratacionesFuturas().isEmpty());
        assertEquals(Boolean.FALSE, db.queryForObject("SELECT activo FROM socio WHERE dni='81000002'", Boolean.class));
        assertFalse(db.queryForObject("SELECT activo FROM socio_membresia WHERE dni_socio='81000002'", Boolean.class));
    }

    private void notificaciones(ApplicationContext contexto) throws Exception {
        var email = mock(EmailService.class);
        var job = new MembresiaNotificacionJob(contexto.getBean(SocioMembresiaRepository.class), email,
                contexto.getBean(com.nexo.gestion.domain.RelojComercial.class));
        var mvc = mvc(new NotificacionController(email, job,
                new com.nexo.gestion.domain.RelojComercial(java.time.Clock.systemUTC())));
        var enEnvio = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);
        when(email.enviarMailHtml(eq("n2-4@example.invalid"), anyString(), isNull())).thenAnswer(invocacion -> {
            if (enEnvio.getCount() != 0) {
                enEnvio.countDown();
                assertTrue(liberar.await(10, TimeUnit.SECONDS));
            }
            return true;
        });
        when(email.enviarMailHtml(eq("n2-5@example.invalid"), anyString(), isNull())).thenReturn(false, true);
        var ejecutor = Executors.newSingleThreadExecutor();
        try {
            var cron = ejecutor.submit(job::ejecutarNotificacionesDiarias);
            try {
                assertTrue(enEnvio.await(10, TimeUnit.SECONDS));
                mvc.perform(post("/notificaciones/ejecutar-cron")).andExpect(status().isConflict());
            } finally {
                liberar.countDown();
            }
            cron.get(10, TimeUnit.SECONDS);
        } finally {
            ejecutor.shutdownNow();
        }
        mvc.perform(post("/notificaciones/ejecutar-cron")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enviadosPorVencer3Dias").value(1));
        assertEquals(0, job.ejecutarCorridaDiaria().enviadosPorVencer());
        verify(email, times(1)).enviarMailHtml(eq("n2-4@example.invalid"), anyString(), isNull());
        verify(email, times(2)).enviarMailHtml(eq("n2-5@example.invalid"), anyString(), isNull());
    }

    @FunctionalInterface
    private interface Operacion {
        Object ejecutar() throws Exception;
    }

    private static void cruzar(ApplicationContext contexto, ExecutorService ejecutor,
                               Operacion primera, Operacion segunda) throws Exception {
        var fuente = contexto.getBean(DataSource.class);
        var tx = new TransactionTemplate(contexto.getBean(PlatformTransactionManager.class));
        var pid = new CompletableFuture<Integer>();
        var escrito = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);
        var ganador = ejecutor.submit(() -> tx.execute(status -> {
            var jdbc = new JdbcTemplate(fuente);
            pid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            try {
                var resultado = primera.ejecutar();
                escrito.countDown();
                assertTrue(liberar.await(12, TimeUnit.SECONDS));
                return resultado;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }));
        Future<?> competidor = null;
        try {
            int bloqueador = pid.get(10, TimeUnit.SECONDS);
            if (!escrito.await(10, TimeUnit.SECONDS)) {
                ganador.get(1, TimeUnit.SECONDS);
                fail("La primera operación no alcanzó el punto de sincronización");
            }
            competidor = ejecutor.submit(segunda::ejecutar);
            var observador = new JdbcTemplate(fuente);
            long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!Boolean.TRUE.equals(observador.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                    WHERE ? = ANY(pg_blocking_pids(pid)))
                    """, Boolean.class, bloqueador))) {
                assertFalse(competidor.isDone(), "El competidor terminó sin esperar el bloqueo");
                assertTrue(System.nanoTime() < limite, "PostgreSQL no observó el bloqueo");
                Thread.sleep(20);
            }
        } finally {
            liberar.countDown();
        }
        ganador.get(10, TimeUnit.SECONDS);
        competidor.get(10, TimeUnit.SECONDS);
    }

    private static MockMvc mvc(Object... controllers) {
        return MockMvcBuilders.standaloneSetup(controllers).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static int stock(JdbcTemplate db, int id) {
        return db.queryForObject("SELECT stock FROM producto WHERE id_producto=?", Integer.class, id);
    }

    private static int contar(JdbcTemplate db, String tabla) {
        return db.queryForObject("SELECT count(*) FROM " + tabla, Integer.class);
    }

    private static DetallePagoCreateDTO producto(int id, int cantidad) {
        return new DetallePagoCreateDTO(cantidad, null, id, null, null);
    }

    private static PagoCreateDTO venta(String dni, DetallePagoCreateDTO... detalles) {
        return new PagoCreateDTO(EstadoPago.PAGADO, dni, 81, "81999999", List.of(detalles));
    }

    private static com.nexo.gestion.dto.PagoDTO ventaProductos(PagoService pagos, DetallePagoCreateDTO... detalles) {
        var venta = venta(null, detalles);
        venta.setConfirmacionImpacto(pagos.previsualizarCobertura(venta).token());
        return pagos.crearPago(venta);
    }

    private static void sembrar(JdbcTemplate db, LocalDate hoy) {
        db.update("INSERT INTO puesto(id_puesto,nombre) VALUES (81,'N2')");
        db.update("""
                INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto)
                VALUES ('81999999','N2','81999999','n2-employee@example.invalid','2000-01-01',81)
                """);
        db.update("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (81,'N2')");
        db.update("INSERT INTO descuento(id_descuento,nombre,porcentaje,activo) VALUES (81,'N2',5,true)");
        db.update("""
                INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia)
                VALUES (81,'N2',7,100,true,'FUNCIONAL')
                """);
        db.update("""
                INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version)
                VALUES (81,'N2-A',10,1,true,0),(82,'N2-B',10,3,true,0),(83,'N2-C',10,3,true,0),(84,'N2-D',10,5,true,0)
                """);
        for (int i = 1; i <= 5; i++) {
            String dni = "8100000" + i;
            db.update("""
                    INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
                    VALUES (?,'N2',?,?,'2000-01-01',?)
                    """, dni, dni, "n2-" + i + "@example.invalid", i == 5 ? Boolean.TRUE : null);
        }
        db.update("""
                INSERT INTO socio_membresia(dni_socio,id_membresia,activo,fecha_inicio,fecha_hasta,precio)
                VALUES ('81000002',81,true,?,?,100), ('81000004',81,true,?,?,100), ('81000005',81,true,?,?,100)
                """, hoy.plusDays(5), hoy.plusDays(11), hoy.minusDays(3), hoy.plusDays(3), hoy.minusDays(3), hoy.plusDays(3));
        db.update("""
                INSERT INTO rutina(id_rutina,nombre,dni_socio,dni_empleado)
                VALUES (81,'N2',NULL,'81999999'),(82,'N2','81000001','81999999'),
                       (83,'N2','81000002','81999999'),(84,'N2','81000004','81999999')
                """);
    }
}
