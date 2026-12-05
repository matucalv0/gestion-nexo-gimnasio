package com.nexo.gestion.testguard;

import java.util.Objects;

/** The same gate is used for Docker inspection and synthetic negative tests. */
final class SandboxIdentity {
    record State(String id, String image, String label, String port, boolean running) {}

    @FunctionalInterface
    interface Opening<T> { T open() throws java.sql.SQLException; }

    static <T> T openAfterVerification(Runnable verification, Opening<T> opening)
            throws java.sql.SQLException {
        verification.run();
        return opening.open();
    }

    static void verify(State expected, State actual, boolean invalidated) {
        if (invalidated || expected == null || actual == null || !actual.running()
                || !Objects.equals(expected.id(), actual.id())
                || !Objects.equals(expected.image(), actual.image())
                || !Objects.equals(expected.label(), actual.label())
                || !Objects.equals(expected.port(), actual.port())) {
            throw new IllegalStateException("Experimental container identity mismatch");
        }
    }
}
