package com.nexo.gestion.testguard;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El día comercial no puede depender de la zona horaria del navegador.
 * Se ejecuta el mismo módulo de fechas bajo husos muy distintos.
 */
class ZonaHorariaNavegadorTest {

    @Test
    void elDiaComercialEsIgualEnCualquierZonaDelNavegador() throws Exception {
        for (String zona : List.of("UTC", "America/Argentina/Buenos_Aires", "Pacific/Kiritimati",
                "Pacific/Pago_Pago", "Asia/Tehran")) {
            var resultado = ejecutarNode(zona);
            assertEquals(0, resultado.exitCode(),
                    "Falló con TZ=" + zona + "\n" + resultado.salida());
            assertTrue(resultado.salida().contains("zona-horaria-navegador: OK"),
                    "Salida inesperada con TZ=" + zona + ": " + resultado.salida());
        }
    }

    private static Resultado ejecutarNode(String zona) throws IOException, InterruptedException {
        var builder = new ProcessBuilder("node", "--test", "src/test/js/zona-horaria-navegador.test.mjs");
        builder.redirectErrorStream(true);
        Map<String, String> entorno = builder.environment();
        entorno.put("TZ", zona);
        var process = builder.start();
        String salida = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Resultado(process.waitFor(), salida);
    }

    private record Resultado(int exitCode, String salida) {
    }
}
