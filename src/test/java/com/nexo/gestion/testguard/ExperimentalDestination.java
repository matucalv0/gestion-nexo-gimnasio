package com.nexo.gestion.testguard;

import java.util.Map;
import java.util.Objects;

/**
 * Validation logic for a future isolated bootstrap. This class does not
 * authorize Spring or prove that a container exists.
 */
final class ExperimentalDestination {
    record Proof(String containerId, String jdbcUrl, String username, String password) {}

    static void validate(Map<String, String> inherited, String datasourceUrl,
            String flywayUrl, String username, String password, Proof proof) {
        if (inherited.keySet().stream().anyMatch(k -> k.toUpperCase(java.util.Locale.ROOT).startsWith("DB_"))) {
            throw new IllegalStateException("Inherited DB_* configuration is not allowed");
        }
        if (proof == null || blank(proof.containerId()) || blank(proof.jdbcUrl())
                || blank(proof.username()) || blank(proof.password())) {
            throw new IllegalStateException("Incomplete experimental destination");
        }
        if (!Objects.equals(proof.jdbcUrl(), datasourceUrl)
                || !Objects.equals(proof.jdbcUrl(), flywayUrl)
                || !Objects.equals(proof.username(), username)
                || !Objects.equals(proof.password(), password)) {
            throw new IllegalStateException("Experimental destination mismatch");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
