package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Stdio transport only: the JS process cannot select an HTTP destination or database. */
final class FinancialFrontendReview {
    static void run(DataSource ds, MockMvc mvc, String jwt) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.executeUpdate("INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo) " +
                    "VALUES ('99999991','Review','99999991','review@example.invalid','2000-01-01',false)");
            s.executeUpdate("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version) " +
                    "VALUES (9901,'Review',10,5,true,0)");
        }
        var mapper = new ObjectMapper();
        var process = new ProcessBuilder("node", "src/test/js/financial-flows-review.mjs")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var input = process.inputReader(StandardCharsets.UTF_8);
             var output = process.outputWriter(StandardCharsets.UTF_8)) {
            int writes = 0;
            for (String line; (line = input.readLine()) != null; ) {
                var call = mapper.readTree(line);
                if (call.has("done")) {
                    assertEquals(6, writes);
                    assertEquals(0, process.waitFor());
                    return;
                }
                String path = call.get("path").asText();
                boolean post = call.has("body");
                boolean vistaPrevia = path.equals("/pagos/vista-previa-cobertura");
                assertTrue(post ? path.equals("/pagos") || path.equals("/gastos") || vistaPrevia
                        : path.equals("/empleados") || path.equals("/mediosdepago"));
                var request = post ? MockMvcRequestBuilders.post(path).contentType("application/json")
                        .content(call.get("body").asText()) : MockMvcRequestBuilders.get(path);
                var response = mvc.perform(request.cookie(new jakarta.servlet.http.Cookie("jwt", jwt)))
                        .andReturn().getResponse();
                if (vistaPrevia) assertEquals(200, response.getStatus(), response.getContentAsString());
                if (post && !vistaPrevia) {
                    assertEquals(201, response.getStatus(), response.getContentAsString());
                    String key = mapper.readTree(call.get("body").asText()).get("idempotencyKey").asText();
                    String table = path.equals("/gastos") ? "gasto" : "pago";
                    try (var c = ds.getConnection(); var q = c.prepareStatement(
                            "SELECT count(*) FROM " + table + " WHERE idempotency_key=?")) {
                        q.setString(1, key);
                        try (var rows = q.executeQuery()) {
                            assertTrue(rows.next());
                            assertEquals(1, rows.getInt(1), "committed effect after attempt " + writes);
                        }
                    }
                    writes++;
                    try (var c = ds.getConnection(); var s = c.createStatement(); var rows = s.executeQuery(
                            "SELECT (SELECT stock FROM producto WHERE id_producto=9901), " +
                            "(SELECT count(*) FROM socio_membresia WHERE dni_socio='99999991')")) {
                        assertTrue(rows.next());
                        assertEquals(4, rows.getInt(1));
                        assertEquals(writes >= 5 ? 1 : 0, rows.getInt(2));
                    }
                }
                output.write(mapper.writeValueAsString(java.util.Map.of(
                        "status", response.getStatus(), "body", response.getContentAsString())));
                output.newLine();
                output.flush();
            }
            fail("Frontend process exited before completing all flows");
        } finally {
            process.destroyForcibly();
        }
    }
}
