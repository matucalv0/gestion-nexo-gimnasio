package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class HostOverrideConfigurationTest {
    @Test
    void inheritedHostOverrideIsRejectedBeforeSandboxExists() {
        assertEquals("not-local.invalid", System.getenv("TESTCONTAINERS_HOST_OVERRIDE"));
        int docker = LocalDocker.FACTORY_ENTRIES.get(), jdbc = PostgresSandbox.JDBC_OPENINGS.get();
        {
            var failure = assertThrows(IllegalStateException.class, PostgresSandbox::start);
            assertEquals("TESTCONTAINERS_HOST_OVERRIDE is not allowed", failure.getMessage());
            assertEquals(docker, LocalDocker.FACTORY_ENTRIES.get());
            assertEquals(jdbc, PostgresSandbox.JDBC_OPENINGS.get());
        }
    }
}
