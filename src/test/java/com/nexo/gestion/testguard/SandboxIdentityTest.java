package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SandboxIdentityTest {
    private final SandboxIdentity.State expected =
            new SandboxIdentity.State("container", "image", "run", "12345", true);

    private void rejected(SandboxIdentity.State actual, boolean invalidated) {
        AtomicInteger independentOpeningProbe = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> SandboxIdentity.openAfterVerification(
                () -> SandboxIdentity.verify(expected, actual, invalidated),
                () -> { independentOpeningProbe.incrementAndGet(); return null; }));
        assertEquals(0, independentOpeningProbe.get());
    }

    @Test void rejectsDifferentContainer() {
        rejected(new SandboxIdentity.State("other", "image", "run", "12345", true), false);
    }
    @Test void rejectsDifferentLabel() {
        rejected(new SandboxIdentity.State("container", "image", "other", "12345", true), false);
    }
    @Test void rejectsDifferentPort() {
        rejected(new SandboxIdentity.State("container", "image", "run", "54321", true), false);
    }
    @Test void rejectsStoppedContainer() {
        rejected(new SandboxIdentity.State("container", "image", "run", "12345", false), false);
    }
    @Test void rejectsInvalidatedAuthorization() {
        rejected(expected, true);
    }
    @Test void rejectsDifferentImage() {
        rejected(new SandboxIdentity.State("container", "other", "run", "12345", true), false);
    }
}
