package com.nexo.gestion.testguard;

import com.nexo.gestion.domain.CoberturaTemporal;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Vista previa manual: arranca el mismo contexto experimental, esta vez con HTTP local real. */
@EnabledIfSystemProperty(named = "nexo.preview.h3", matches = "true")
class VistaPreviaH3Test {
    @Test
    void servirHastaQueElOperadorDetengaLaVistaPrevia() throws Exception {
        var detener = Path.of("target", "detener-vista-h3");
        Files.deleteIfExists(detener);
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            assertEquals(14, Flyway.configure().dataSource(sandbox.dataSource()).baselineOnMigrate(true)
                    .baselineVersion("0").load().migrate().migrationsExecuted);
            FixturesRetroactivos.sembrar(sandbox.dataSource(), CoberturaTemporal.hoy());
            sandbox.activate();
            var app = new ExperimentalSpring(FullExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.SERVLET);
            app.addInitializers(context -> context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("vista-previa-h3", Map.of(
                            "server.address", "127.0.0.1", "server.port", 8187,
                            "spring.jpa.hibernate.ddl-auto", "validate", "spring.jpa.show-sql", false,
                            "spring.devtools.restart.enabled", false, "cron.membresia.notificacion", "-"))));
            try (var contexto = app.run()) {
                FixturesRetroactivos.usuarios(contexto);
                System.out.println("Vista previa H3 disponible en http://127.0.0.1:8187/login.html");
                var carpeta = detener.toAbsolutePath().getParent();
                try (var eventos = carpeta.getFileSystem().newWatchService()) {
                    carpeta.register(eventos, java.nio.file.StandardWatchEventKinds.ENTRY_CREATE);
                    while (!Files.exists(detener)) {
                        var clave = eventos.take();
                        clave.pollEvents();
                        if (!clave.reset()) throw new IllegalStateException("No se puede observar la señal de detención");
                    }
                }
            }
        } finally {
            Files.deleteIfExists(detener);
        }
    }
}
