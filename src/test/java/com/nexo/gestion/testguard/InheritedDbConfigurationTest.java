package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

class InheritedDbConfigurationTest {
    @Test
    void inheritedSyntheticDbConfigurationIsRejectedBeforeAnotherConnection() throws Exception {
        assertEquals("jdbc:synthetic:inherited", System.getenv("DB_URL"),
                "Run only with the explicitly synthetic DB_URL");
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            sandbox.activate();
            int before = sandbox.connectionAttempts();
            var app = new ExperimentalSpring(MinimalExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.NONE);
            var failure = assertThrows(IllegalStateException.class, app::run);
            assertEquals("External database configuration is prohibited", failure.getMessage());
            assertEquals(before, sandbox.connectionAttempts());
        }
    }
}
