package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestContextManager;

class BootInterceptionTest {
    private static final AtomicInteger BEAN_CREATIONS = new AtomicInteger();

    @TestConfiguration(proxyBeanMethods = false)
    static class SyntheticConfiguration {
        @Bean
        Object connectionProbe() {
            BEAN_CREATIONS.incrementAndGet();
            return new Object(); // No datasource, JDBC driver, or network operation exists here.
        }
    }

    @SpringBootTest(classes = SyntheticConfiguration.class, properties = {
            "spring.datasource.url=jdbc:synthetic:other",
            "spring.flyway.url=jdbc:synthetic:other",
            "spring.flyway.enabled=true"
    })
    static class SyntheticIntegration {}

    private void blocked(String... args) {
        BEAN_CREATIONS.set(0);
        SpringApplication application = new SpringApplication(SyntheticConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setLogStartupInfo(false);
        Exception failure = assertThrows(Exception.class, () -> application.run(args));
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertInstanceOf(IllegalStateException.class, cause);
        assertEquals(BlockIntegrationEnvironment.MESSAGE, cause.getMessage());
        assertEquals(0, BEAN_CREATIONS.get());
    }

    @Test
    void blocksUnbootstrappedIntegrationBeforeBeanCreation() {
        blocked();
    }

    @Test
    void blocksDatasourceOverrideBeforeBeanCreation() {
        blocked("--spring.datasource.url=jdbc:synthetic:other");
    }

    @Test
    void blocksIndependentFlywayOverrideBeforeBeanCreation() {
        blocked("--spring.flyway.url=jdbc:synthetic:other", "--spring.flyway.enabled=true");
    }

    @Test
    void springBootTestLoaderIsBlockedBeforeBeanCreation() {
        BEAN_CREATIONS.set(0);
        var manager = new TestContextManager(SyntheticIntegration.class);
        Exception failure = assertThrows(Exception.class,
                () -> manager.getTestContext().getApplicationContext());
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertInstanceOf(IllegalStateException.class, cause);
        assertEquals(BlockIntegrationEnvironment.MESSAGE, cause.getMessage());
        assertEquals(0, BEAN_CREATIONS.get());
    }
}
