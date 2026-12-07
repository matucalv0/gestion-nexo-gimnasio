package com.nexo.gestion.testguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.entity.Rol;
import com.nexo.gestion.entity.Usuario;
import com.nexo.gestion.repository.UsuarioRepository;
import com.nexo.gestion.security.JwtService;
import jakarta.servlet.http.Cookie;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ReprogramacionPostgresTest {
    private static final String SOCIO = "94000001";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void validaAdelantoCadenaConflictosYRollback() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            assertEquals(14, Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate().migrationsExecuted);
            try (var context = PagoDuracionPostgresTest.contextoProtegido(sandbox)) {
                var lab = new Laboratorio(new JdbcTemplate(ds),
                        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build(),
                        cookie(context, "d7-admin", Rol.ADMIN), CoberturaTemporal.hoy());
                lab.sembrar();
                verificarRechazos(lab, cookie(context, "d7-empleado", Rol.EMPLEADO));
                verificarIndividual(lab, cookie(context, "d7-otro-admin", Rol.ADMIN));
                verificarCadena(lab);
                verificarRollbackYConcurrencia(lab);
                verificarCupoHeredado(lab);
            }
        }
    }

    private static void verificarRechazos(Laboratorio l, Cookie empleado) throws Exception {
        l.contrato(SOCIO, 9451, -31, true);
        l.contrato(SOCIO, 9452, 0, true);
        l.contrato(SOCIO, 9453, 31, true);
        l.contrato(SOCIO, 9454, 62, false);
        l.db.update("UPDATE socio_membresia SET activo=false WHERE id_sm=9453");
        l.pago(9455, 9452, "PAGADO");
        String antes = l.estado();
        for (int id : List.of(9451, 9452, 9453, 9454)) {
            l.mvc.perform(get(ruta(SOCIO, id) + "/vista-previa").cookie(l.admin)).andExpect(status().isConflict());
            l.confirmar(SOCIO, id, "no-confirmado", l.admin, 409);
        }
        l.mvc.perform(get(ruta(SOCIO, 9454) + "/vista-previa").cookie(empleado)).andExpect(status().isForbidden());
        l.confirmar(SOCIO, 9454, "token", empleado, 403);
        assertEquals(antes, l.estado());

        String ambiguo = "94000004";
        l.contrato(ambiguo, 9460, 5, true);
        l.pago(9461, 9460, "PENDIENTE");
        l.mvc.perform(get(ruta(ambiguo, 9460) + "/vista-previa").cookie(l.admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("único pago")));

        String historico = "94000005";
        l.contrato(historico, 9470, 5, false);
        l.asistencia(historico, 0, "PENDIENTE");
        l.db.update("UPDATE membresia SET asistencias_por_semana=-1 WHERE id_membresia=9401");
        String sinSnapshot = l.estado();
        l.mvc.perform(get(ruta(historico, 9470) + "/vista-previa").cookie(l.admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("no tiene un cupo de asistencias verificable")));
        l.confirmar(historico, 9470, "no-confirmado", l.admin, 409);
        assertEquals(sinSnapshot, l.estado());
        l.db.update("UPDATE membresia SET asistencias_por_semana=1 WHERE id_membresia=9401");
    }

    private static void verificarIndividual(Laboratorio l, Cookie otroAdmin) throws Exception {
        String dni = "94000002";
        l.contrato(dni, 9410, 5, true);
        l.asistencia(dni, -1, "VALIDA");
        l.asistencia(dni, 0, "PENDIENTE");
        l.asistencia(dni, 35, "VALIDA");
        String previo = l.estado();
        String finanzas = l.finanzas();
        JsonNode vista = l.vista(dni, 9410);
        assertEquals(previo, l.estado());
        assertEquals(0, vista.get("cobroAdicional").decimalValue().signum());
        assertEquals(1, vista.get("contratos").size());
        var periodo = vista.get("contratos").get(0);
        assertEquals(31, periodo.get("duracionDias").asInt());
        assertEquals(l.hoy.plusDays(5).toString(), periodo.get("inicioAnterior").asText());
        assertEquals(l.hoy.toString(), periodo.get("inicioNuevo").asText());
        assertEquals(l.hoy.plusDays(30).toString(), periodo.get("finNuevo").asText());
        assertEquals(2, periodo.at("/cupo/semanal").asInt());
        assertFalse(periodo.at("/cupo/deCatalogo").asBoolean());
        String token = vista.get("token").asText();
        l.confirmar(dni, 9410, token, otroAdmin, 409);
        assertEquals(previo, l.estado());
        l.db.update("UPDATE membresia SET asistencias_por_semana=3, version=version+1 WHERE id_membresia=9401");
        assertEquals(token, l.vista(dni, 9410).get("token").asText());
        l.confirmar(dni, 9410, token, l.admin, 204);
        l.confirmar(dni, 9410, token, l.admin, 409);
        assertEquals(finanzas, l.finanzas());
        assertEquals(List.of("VALIDA:-", "VALIDA:9410", "PENDIENTE:-"), l.db.queryForList("""
                SELECT estado_asistencia || ':' || coalesce(id_sm::text,'-') FROM asistencia WHERE dni=? ORDER BY fecha_hora
                """, String.class, dni));
        assertEquals(l.hoy.plusDays(5), l.db.queryForObject(
                "SELECT inicio_contratado FROM socio_membresia WHERE id_sm=9410", LocalDate.class));
        l.disponibles(dni, 8);
        // La reversión del propio pago no trata el adelanto como un movimiento de la compra.
        l.mvc.perform(patch("/pagos/9410/anular").cookie(l.admin)).andExpect(status().isNoContent());
    }

    private static void verificarCadena(Laboratorio l) throws Exception {
        String dni = "94000003";
        l.contrato(dni, 9420, 6, false);
        l.contrato(dni, 9421, 37, false);
        l.contrato(dni, 9422, 68, false);
        l.contrato(dni, 9423, 6, false);
        l.contrato(dni, 9424, 6, false);
        l.contrato(dni, 9425, 101, false);
        l.mvc.perform(get(ruta(dni, 9420) + "/vista-previa").cookie(l.admin)).andExpect(status().isConflict());
        l.mvc.perform(patch("/pagos/9423/anular").cookie(l.admin)).andExpect(status().isNoContent());
        l.mvc.perform(get(ruta(dni, 9420) + "/vista-previa").cookie(l.admin)).andExpect(status().isConflict());
        l.mvc.perform(patch("/pagos/9424/anular").cookie(l.admin)).andExpect(status().isNoContent());
        String finanzas = l.finanzas();
        JsonNode vista = l.vista(dni, 9420);
        var periodos = vista.get("contratos");
        assertEquals(3, periodos.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(9420 + i, periodos.get(i).get("idSm").asInt());
            assertEquals(31, periodos.get(i).get("duracionDias").asInt());
            assertEquals(l.hoy.plusDays(31L * i).toString(), periodos.get(i).get("inicioNuevo").asText());
            assertTrue(periodos.get(i).at("/cupo/deCatalogo").asBoolean());
        }
        l.confirmar(dni, 9420, vista.get("token").asText(), l.admin, 204);
        assertEquals(finanzas, l.finanzas());
        assertEquals(List.of(0, 31, 62, 101), l.db.queryForList("""
                SELECT fecha_inicio - cast(? as date) FROM socio_membresia WHERE dni_socio=? AND activo ORDER BY id_sm
                """, Integer.class, l.hoy, dni));
        assertEquals(List.of("9420:9420", "9421:9421", "9422:9422"), l.db.queryForList("""
                SELECT id_sm || ':' || id_pago FROM cambio_cobertura
                WHERE id_sm BETWEEN 9420 AND 9422 AND operacion='REPROGRAMACION' ORDER BY id
                """, String.class));
        l.verificarSnapshotNulo(dni, 6);
    }

    private static void verificarRollbackYConcurrencia(Laboratorio l) throws Exception {
        String dni = "94000006";
        l.contrato(dni, 9430, 5, false);
        l.contrato(dni, 9431, 36, false);
        l.contrato(dni, 9432, 5, false);
        l.mvc.perform(patch("/pagos/9432/anular").cookie(l.admin)).andExpect(status().isNoContent());
        String token = l.vista(dni, 9430).get("token").asText();
        l.db.execute("ALTER TABLE cambio_cobertura ADD CONSTRAINT fallo_d7 CHECK (id_sm <> 9431)");
        String antes = l.estado();
        l.confirmar(dni, 9430, token, l.admin, 409);
        assertEquals(antes, l.estado());
        l.db.execute("ALTER TABLE cambio_cobertura DROP CONSTRAINT fallo_d7");
        l.db.update("UPDATE socio_membresia SET version=version+1 WHERE id_sm=9431");
        l.confirmar(dni, 9430, token, l.admin, 409);
        String fresco = l.vista(dni, 9430).get("token").asText();

        var salida = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var una = pool.submit(() -> { salida.await(); return l.confirmar(dni, 9430, fresco, l.admin); });
            var otra = pool.submit(() -> { salida.await(); return l.confirmar(dni, 9430, fresco, l.admin); });
            salida.countDown();
            var estados = List.of(una.get(20, TimeUnit.SECONDS), otra.get(20, TimeUnit.SECONDS)).stream().sorted().toList();
            assertEquals(List.of(204, 409), estados);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(2, l.db.queryForObject(
                "SELECT count(*) FROM cambio_cobertura WHERE id_sm IN (9430,9431)", Integer.class));
    }

    private static void verificarCupoHeredado(Laboratorio l) throws Exception {
        String dni = "94000007";
        l.contrato(dni, 9480, 5, false);
        String antiguo = l.vista(dni, 9480).get("token").asText();
        String previo = l.estado();
        // La confirmación espera al escritor y lee el cupo recién confirmado.
        var pool = Executors.newSingleThreadExecutor();
        try (var conexion = l.db.getDataSource().getConnection();
             var sql = conexion.createStatement()) {
            conexion.setAutoCommit(false);
            int pid;
            try (var filas = sql.executeQuery("SELECT pg_backend_pid()")) {
                assertTrue(filas.next());
                pid = filas.getInt(1);
            }
            sql.executeUpdate("UPDATE membresia SET asistencias_por_semana=2, version=version+1 WHERE id_membresia=9401");
            var resultado = pool.submit(() -> l.confirmar(dni, 9480, antiguo, l.admin));
            long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            boolean bloqueada = false;
            do {
                bloqueada = Boolean.TRUE.equals(l.db.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                          WHERE ? = ANY(pg_blocking_pids(pid)) AND query LIKE '%FOR SHARE OF m%')
                        """, Boolean.class, pid));
                if (!bloqueada) Thread.sleep(20);
            } while (!bloqueada && System.nanoTime() < limite);
            assertTrue(bloqueada, "la confirmación debe esperar el lock del catálogo");
            conexion.commit();
            assertEquals(409, resultado.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(previo, l.estado());

        var vista = l.vista(dni, 9480);
        assertEquals(2, vista.at("/contratos/0/cupo/semanal").asInt());
        assertEquals(31, vista.at("/contratos/0/duracionDias").asInt());
        assertFalse(vista.at("/contratos/0/cupo/ilimitado").asBoolean());
        assertEquals(0, vista.get("cobroAdicional").decimalValue().signum());
        String finanzas = l.finanzas();
        l.confirmar(dni, 9480, vista.get("token").asText(), l.admin, 204);
        assertEquals(finanzas, l.finanzas());
        l.verificarSnapshotNulo(dni, 1);
        assertEquals(100, l.db.queryForObject("SELECT precio FROM socio_membresia WHERE id_sm=9480", Integer.class));
        l.disponibles(dni, 9);
        l.mvc.perform(post("/socios/" + dni + "/asistencias").cookie(l.admin)).andExpect(status().isOk());
        assertEquals(1, l.db.queryForObject("SELECT count(*) FROM asistencia WHERE id_sm=9480 AND estado_asistencia='VALIDA'", Integer.class));
        l.disponibles(dni, 8);

        String ilimitado = "94000008";
        l.contrato(ilimitado, 9490, 5, false);
        l.asistencia(ilimitado, 0, "PENDIENTE");
        l.asistencia(ilimitado, 9, "PENDIENTE");
        String limitado = "94000009";
        l.contrato(limitado, 9491, 5, false);
        // La bolsa de 31 días a dos por semana admite nueve de estas diez visitas.
        for (int dia = 0; dia < 10; dia++) l.asistencia(limitado, dia, "PENDIENTE");
        l.confirmar(limitado, 9491, l.vista(limitado, 9491).get("token").asText(), l.admin, 204);
        assertEquals(9, l.db.queryForObject("SELECT count(*) FROM asistencia WHERE id_sm=9491", Integer.class));
        assertEquals(1, l.db.queryForObject(
                "SELECT count(*) FROM asistencia WHERE dni=? AND estado_asistencia='PENDIENTE'", Integer.class, limitado));
        l.disponibles(limitado, 0);

        l.db.update("UPDATE membresia SET asistencias_por_semana=NULL, version=version+1 WHERE id_membresia=9401");
        var sinLimite = l.vista(ilimitado, 9490);
        assertTrue(sinLimite.at("/contratos/0/cupo/ilimitado").asBoolean());
        l.confirmar(ilimitado, 9490, sinLimite.get("token").asText(), l.admin, 204);
        assertEquals(2, l.db.queryForObject("SELECT count(*) FROM asistencia WHERE id_sm=9490", Integer.class));
        l.disponibles(ilimitado, Integer.MAX_VALUE);
        l.disponibles(limitado, Integer.MAX_VALUE);
        l.db.update("UPDATE membresia SET asistencias_por_semana=0, version=version+1 WHERE id_membresia=9401");
        l.disponibles(ilimitado, Integer.MAX_VALUE);
    }

    private static String ruta(String dni, int id) {
        return "/socios/" + dni + "/membresias/" + id + "/reprogramacion";
    }

    private static Cookie cookie(ApplicationContext context, String nombre, Rol rol) {
        var usuario = new Usuario(nombre);
        usuario.setRol(rol);
        usuario.setPassword("synthetic");
        context.getBean(UsuarioRepository.class).save(usuario);
        return new Cookie("jwt", context.getBean(JwtService.class)
                .generarToken(context.getBean(UserDetailsService.class).loadUserByUsername(nombre)));
    }

    private record Laboratorio(JdbcTemplate db, MockMvc mvc, Cookie admin, LocalDate hoy) {
        void sembrar() {
            db.update("INSERT INTO puesto(id_puesto,nombre) VALUES (9401,'synthetic')");
            db.update("""
                    INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto,activo)
                    VALUES ('94999999','synthetic','94999999','employee7@example.invalid','2000-01-01',9401,true)
                    """);
            db.update("INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9401,'synthetic')");
            db.update("""
                    INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
                    VALUES (9401,'Catálogo cambiado',7,81,true,'FUNCIONAL',1)
                    """);
            db.update("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,version) VALUES (9401,'Test',10,8,0)");
            for (int i = 1; i <= 9; i++) {
                db.update("""
                        INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
                        VALUES (?,'synthetic',?,?,'2000-01-01',false)
                        """, "9400000" + i, "9400000" + i, "d7-" + i + "@example.invalid");
            }
        }

        void contrato(String dni, int id, int dias, boolean snapshot) {
            LocalDate inicio = hoy.plusDays(dias);
            LocalDate fin = inicio.plusDays(30);
            db.update("""
                    INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,activo,fecha_inicio,fecha_hasta,precio,
                                               inicio_contratado,fin_contratado,duracion_contratada,nombre_plan_contratado,
                                               tipo_contratado,cupo_semanal_contratado,modalidad_inicio)
                    VALUES (?,?,9401,true,?,?,100,?,?,?,?,?,?,?)
                    """, id, dni, inicio, fin, snapshot ? inicio : null, snapshot ? fin : null, snapshot ? 31 : null,
                    snapshot ? "Original" : null, snapshot ? "FUNCIONAL" : null, snapshot ? 2 : null,
                    snapshot ? "CONTINUAR" : null);
            pago(id, id, "PAGADO");
        }

        void pago(int pago, int contrato, String estado) {
            db.update("""
                    INSERT INTO pago(id_pago,estado,dni_socio,dni_empleado,id_mediopago,monto)
                    SELECT ?,?,dni_socio,'94999999',9401,100 FROM socio_membresia WHERE id_sm=?
                    """, pago, estado, contrato);
            db.update("INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario) VALUES (?,1,?,1,100)",
                    pago, contrato);
        }

        void asistencia(String dni, int dias, String estado) {
            db.update("INSERT INTO asistencia(dni,fecha_hora,estado_asistencia) VALUES (?,?,?)",
                    dni, hoy.plusDays(dias).atTime(15, 0), estado);
        }

        void disponibles(String dni, int cantidad) throws Exception {
            mvc.perform(get("/socios/" + dni + "/asistencias-disponibles").cookie(admin))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.disponibles").value(cantidad));
        }

        void verificarSnapshotNulo(String dni, int cantidad) {
            assertEquals(cantidad, db.queryForObject("""
                    SELECT count(*) FROM socio_membresia WHERE dni_socio=? AND inicio_contratado IS NULL
                      AND fin_contratado IS NULL AND duracion_contratada IS NULL AND nombre_plan_contratado IS NULL
                      AND tipo_contratado IS NULL AND cupo_semanal_contratado IS NULL AND modalidad_inicio IS NULL
                    """, Integer.class, dni));
        }

        JsonNode vista(String dni, int id) throws Exception {
            return JSON.readTree(mvc.perform(get(ruta(dni, id) + "/vista-previa").cookie(admin))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        }

        int confirmar(String dni, int id, String token, Cookie actor) throws Exception {
            return mvc.perform(post(ruta(dni, id)).cookie(actor).contentType("application/json")
                    .content(JSON.writeValueAsString(Map.of("token", token)))).andReturn().getResponse().getStatus();
        }

        void confirmar(String dni, int id, String token, Cookie actor, int estado) throws Exception {
            assertEquals(estado, confirmar(dni, id, token, actor));
        }

        String finanzas() {
            return db.queryForObject("""
                    SELECT json_build_array((SELECT json_agg(p ORDER BY id_pago) FROM pago p),
                      (SELECT json_agg(d ORDER BY id_pago,numero) FROM detalle_pago d),
                      (SELECT json_agg(p ORDER BY id_producto) FROM producto p),
                      (SELECT json_agg(g ORDER BY id_gasto) FROM gasto g))::text
                    """, String.class);
        }

        String estado() {
            return finanzas() + db.queryForObject("""
                    SELECT json_build_array((SELECT json_agg(s ORDER BY dni) FROM socio s),
                      (SELECT json_agg(sm ORDER BY id_sm) FROM socio_membresia sm),
                      (SELECT json_agg(a ORDER BY dni,fecha_hora) FROM asistencia a),
                      (SELECT json_agg(c ORDER BY id) FROM cambio_cobertura c))::text
                    """, String.class);
        }
    }
}
