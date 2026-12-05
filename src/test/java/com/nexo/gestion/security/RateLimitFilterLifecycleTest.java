package com.nexo.gestion.security;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterLifecycleTest {
    @Test
    void keepsLimitAndStopsCleanupThread() throws Exception {
        var existing = Thread.getAllStackTraces().keySet();
        var filter = new RateLimitFilter();
        try {
            Thread worker = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> !existing.contains(t) && t.getName().equals("rate-limit-cleanup"))
                    .findFirst().orElseThrow();
            for (int i = 0; i < 11; i++) {
                var request = new MockHttpServletRequest("POST", "/auth/login");
                request.setRemoteAddr("192.0.2.1");
                var response = new MockHttpServletResponse();
                filter.doFilter(request, response, new MockFilterChain());
                assertEquals(i < 10 ? 200 : 429, response.getStatus());
            }
            filter.destroy();
            worker.join(TimeUnit.SECONDS.toMillis(5));
            assertFalse(worker.isAlive());
        } finally {
            filter.destroy();
        }
    }
}
