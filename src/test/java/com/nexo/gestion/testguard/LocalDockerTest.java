package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LocalDockerTest {
    @Test
    void rejectsHostOverrideBeforeOpening() {
        AtomicInteger opening = new AtomicInteger();
        var failure = assertThrows(IllegalStateException.class, () -> SandboxIdentity.openAfterVerification(
                () -> LocalDocker.verify("not-local.invalid", URI.create("unix:///var/run/docker.sock")),
                () -> { opening.incrementAndGet(); return null; }));
        assertEquals("TESTCONTAINERS_HOST_OVERRIDE is not allowed", failure.getMessage());
        assertEquals(0, opening.get());
    }

    @Test
    void rejectsRemoteDaemonBeforeOpening() {
        AtomicInteger opening = new AtomicInteger();
        var failure = assertThrows(IllegalStateException.class, () -> SandboxIdentity.openAfterVerification(
                () -> LocalDocker.verify(null, URI.create("tcp://not-local.invalid:2375")),
                () -> { opening.incrementAndGet(); return null; }));
        assertEquals("Docker daemon is not an approved local endpoint", failure.getMessage());
        assertEquals(0, opening.get());
    }

    @Test
    void acceptsApprovedLocalSocket() {
        assertDoesNotThrow(() -> LocalDocker.verify(null, URI.create("unix:///var/run/docker.sock")));
    }
}
