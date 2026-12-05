package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

class SpringSourcesGuardTest {
    private static final AtomicInteger PROBE = new AtomicInteger();
    private static final AtomicInteger EXTENSIONS = new AtomicInteger();

    public static class ExternalInitializer implements org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            EXTENSIONS.incrementAndGet();
        }
    }

    public static class ExternalListener implements org.springframework.context.ApplicationListener<org.springframework.context.ApplicationEvent> {
        @Override public void onApplicationEvent(org.springframework.context.ApplicationEvent event) {
            EXTENSIONS.incrementAndGet();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ExtraSource {
        @Bean Object forbiddenProbe() { PROBE.incrementAndGet(); return new Object(); }
    }

    @Test
    void rejectsDelegatedExtensionsBeforeExecution(@TempDir Path dir) throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            sandbox.activate();
            EXTENSIONS.set(0);
            int before = sandbox.connectionAttempts();
            var initializer = assertThrows(IllegalStateException.class, () -> app().run(
                    "--context.initializer.classes=" + ExternalInitializer.class.getName()));
            assertEquals("External Spring extension is prohibited: context.initializer.classes", initializer.getMessage());
            Path config = dir.resolve("listener.properties");
            Files.writeString(config, "context.listener.classes=" + ExternalListener.class.getName() + "\n");
            var listener = assertThrows(IllegalStateException.class, () -> app().run(
                    "--spring.config.additional-location=" + config.toUri()));
            assertEquals("External Spring extension is prohibited: context.listener.classes", listener.getMessage());
            assertEquals(0, EXTENSIONS.get());
            assertEquals(before, sandbox.connectionAttempts());
        }
    }

    private static SpringApplication app() {
        var app = new ExperimentalSpring(MinimalExperimentalContext.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        return app;
    }

    private static void rejected(SpringApplication app, String... args) {
        PROBE.set(0);
        var error = assertThrows(IllegalStateException.class, () -> app.run(args));
        assertEquals("Experimental Spring sources changed", error.getMessage());
        assertEquals(0, PROBE.get());
    }

    @Test
    void rejectsAdditionalSourcesAfterBindingAndInitializers(@TempDir Path dir) throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            sandbox.activate();
            int openings = sandbox.connectionAttempts();
            rejected(app(), "--spring.main.sources=" + ExtraSource.class.getName());
            Path config = dir.resolve("source.properties");
            Files.writeString(config, "spring.main.sources=" + ExtraSource.class.getName() + "\n");
            rejected(app(), "--spring.config.additional-location=" + config.toUri());
            var late = app();
            late.addInitializers(context -> late.addPrimarySources(Set.of(ExtraSource.class)));
            rejected(late);
            PROBE.set(0);
            var injected = app();
            injected.addInitializers(context -> {
                var definition = new org.springframework.beans.factory.support.GenericBeanDefinition();
                definition.setBeanClass(ExtraSource.class);
                ((org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory())
                        .registerBeanDefinition("unauthorizedProbe", definition);
            });
            var failure = assertThrows(IllegalStateException.class, injected::run);
            assertTrue(failure.getMessage().startsWith("Unauthorized experimental bean definition: unauthorizedProbe "));
            assertEquals(0, PROBE.get());
            assertEquals(openings, sandbox.connectionAttempts());
        }
    }
}
