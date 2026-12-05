package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ExperimentalDestinationTest {
    private static final String URL = "jdbc:synthetic:container";
    private static final String USER = "synthetic-user";
    private static final String PASSWORD = "synthetic-password";
    private final AtomicInteger openings = new AtomicInteger();
    private final ExperimentalDestination.Proof proof =
            new ExperimentalDestination.Proof("synthetic-container-id", URL, USER, PASSWORD);

    private void simulate(Map<String, String> inherited, String datasource, String flyway,
            String username, String password, ExperimentalDestination.Proof authorization) {
        ExperimentalDestination.validate(inherited, datasource, flyway, username, password, authorization);
        openings.incrementAndGet(); // A counter only: this method cannot open a connection.
    }

    private void rejected(Runnable attempt) {
        assertThrows(IllegalStateException.class, attempt::run);
        assertEquals(0, openings.get());
    }

    @Test
    void refusesMissingAuthorizationBeforeOpening() {
        rejected(() -> simulate(Map.of(), URL, URL, USER, PASSWORD, null));
    }

    @Test
    void refusesInheritedDbVariablesBeforeOpening() {
        rejected(() -> simulate(Map.of("DB_URL", "synthetic-inherited"), URL, URL, USER, PASSWORD, proof));
    }

    @Test
    void refusesDatasourceOverrideBeforeOpening() {
        rejected(() -> simulate(Map.of(), "jdbc:synthetic:other", URL, USER, PASSWORD, proof));
    }

    @Test
    void refusesIndependentFlywayOverrideBeforeOpening() {
        rejected(() -> simulate(Map.of(), URL, "jdbc:synthetic:other", USER, PASSWORD, proof));
    }

    @Test
    void refusesDifferentCredentialsBeforeOpening() {
        rejected(() -> simulate(Map.of(), URL, URL, "other", PASSWORD, proof));
    }

    @Test
    void refusesIncompleteAuthorizationBeforeOpening() {
        var incomplete = new ExperimentalDestination.Proof("", URL, USER, PASSWORD);
        rejected(() -> simulate(Map.of(), URL, URL, USER, PASSWORD, incomplete));
    }

    @Test
    void acceptsMatchingSyntheticValuesWithoutAnyConnection() {
        simulate(Map.of(), URL, URL, USER, PASSWORD, proof);
        assertEquals(1, openings.get());
    }
}
