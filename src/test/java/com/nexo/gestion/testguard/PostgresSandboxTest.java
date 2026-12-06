package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.SQLException;
import java.sql.DriverManager;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class PostgresSandboxTest {
    @Test
    void closeWaitsForConnectionEstablishment() throws Exception {
        var sandbox = PostgresSandbox.start();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closing = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var closingThread = new AtomicReference<Thread>();
        var pool = Executors.newFixedThreadPool(2);
        try {
            sandbox.initializeMarker();
            sandbox.activate();
            var dataSource = sandbox.dataSource((url, user, password) -> {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new SQLException("probe timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("probe interrupted", e);
                }
                throw new SQLException("synthetic probe does not connect");
            });
            var opening = pool.submit(() -> assertThrows(SQLException.class, dataSource::getConnection));
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            var closer = pool.submit(() -> {
                closingThread.set(Thread.currentThread());
                closing.countDown();
                sandbox.close();
                finished.countDown();
            });
            assertTrue(closing.await(10, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!sandbox.isCloseQueued(closingThread.get()) && System.nanoTime() < deadline) {
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            }
            assertTrue(sandbox.isCloseQueued(closingThread.get()), "close must queue behind opening");
            assertEquals(1, finished.getCount());
            release.countDown();
            opening.get(10, TimeUnit.SECONDS);
            closer.get(20, TimeUnit.SECONDS);
            assertEquals(0, finished.getCount());
            assertNull(PostgresSandbox.current());
            assertThrows(IllegalStateException.class, dataSource::getConnection);
            try (var next = PostgresSandbox.start()) {
                assertNotEquals(sandbox.id(), next.id());
            }
        } finally {
            release.countDown();
            pool.shutdownNow();
            sandbox.close();
        }
    }

    @Test
    void isolatedContainerAllowsOnlyItsMinimalContextAndStops(@TempDir Path temp) throws Exception {
        String id;
        DataSource dataSource;
        AtomicInteger independentOpenings = new AtomicInteger();
        AtomicReference<Connection> lastConnection = new AtomicReference<>();
        try (var sandbox = PostgresSandbox.start()) {
            id = sandbox.id();
            sandbox.initializeMarker();
            sandbox.activate();
            AtomicInteger blockedOpenings = new AtomicInteger();
            PostgresSandbox.JdbcOpener forbiddenOpen = (url, user, password) -> {
                blockedOpenings.incrementAndGet();
                throw new SQLException("synthetic opener must not run");
            };
            var wrongId = sandbox.dataSource(forbiddenOpen, state -> new SandboxIdentity.State(
                    "wrong", state.image(), state.label(), state.port(), state.running()));
            var wrongLabel = sandbox.dataSource(forbiddenOpen, state -> new SandboxIdentity.State(
                    state.id(), state.image(), "wrong", state.port(), state.running()));
            var wrongPort = sandbox.dataSource(forbiddenOpen, state -> new SandboxIdentity.State(
                    state.id(), state.image(), state.label(), "1", state.running()));
            var stopped = sandbox.dataSource(forbiddenOpen, state -> new SandboxIdentity.State(
                    state.id(), state.image(), state.label(), state.port(), false));
            var inspectFailure = sandbox.dataSource(forbiddenOpen, state -> {
                throw new IllegalStateException("synthetic Docker inspection failure");
            });
            for (var rejected : java.util.List.of(wrongId, wrongLabel, wrongPort, stopped)) {
                assertEquals("Experimental container identity mismatch",
                        assertThrows(IllegalStateException.class, rejected::getConnection).getMessage());
            }
            assertEquals("synthetic Docker inspection failure",
                    assertThrows(IllegalStateException.class, inspectFailure::getConnection).getMessage());
            assertEquals(0, blockedOpenings.get());
            int beforeOverrides = sandbox.connectionAttempts();
            var inherited = new MockEnvironment();
            inherited.getPropertySources().addFirst(
                    new MapPropertySource("systemEnvironment", java.util.Map.of("DB_URL", "jdbc:synthetic:other")));
            assertThrows(IllegalStateException.class, () -> sandbox.verifyEnvironment(inherited));
            var badDatasource = new ExperimentalSpring(MinimalExperimentalContext.class);
            badDatasource.setWebApplicationType(WebApplicationType.NONE);
            assertEquals("External database configuration is prohibited",
                    assertThrows(IllegalStateException.class,
                            () -> badDatasource.run("--spring.datasource.url=jdbc:synthetic:other")).getMessage());
            var badFlyway = new ExperimentalSpring(MinimalExperimentalContext.class);
            badFlyway.setWebApplicationType(WebApplicationType.NONE);
            assertEquals("External database configuration is prohibited",
                    assertThrows(IllegalStateException.class,
                            () -> badFlyway.run("--spring.flyway.url=jdbc:synthetic:other")).getMessage());
            var badSources = new ExperimentalSpring(MinimalExperimentalContext.class,
                    BootInterceptionTest.SyntheticConfiguration.class);
            badSources.setWebApplicationType(WebApplicationType.NONE);
            assertEquals(BlockIntegrationEnvironment.MESSAGE,
                    assertThrows(IllegalStateException.class, badSources::run).getMessage());
            assertEquals(beforeOverrides, sandbox.connectionAttempts());
            var app = new ExperimentalSpring(MinimalExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.NONE);
            var config = temp.resolve("synthetic.properties");
            Files.writeString(config, "spring.flyway.url=jdbc:synthetic:other\n");
            app.addInitializers(context -> context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("late-initializer", java.util.Map.of(
                            "spring.datasource.url", "jdbc:synthetic:other"))));
            try (var context = app.run("--spring.config.additional-location=" + config.toUri())) {
                assertEquals("jdbc:synthetic:other", context.getEnvironment().getProperty("spring.datasource.url"));
                assertEquals("jdbc:synthetic:other", context.getEnvironment().getProperty("spring.flyway.url"));
                assertTrue(context.getBeansOfType(org.flywaydb.core.Flyway.class).isEmpty());
                assertTrue(context.getBeansOfType(org.springframework.mail.javamail.JavaMailSender.class).isEmpty());
                assertTrue(context.getBeansOfType(org.springframework.scheduling.config.ScheduledTaskRegistrar.class).isEmpty());
                try (var actual = context.getBean(DataSource.class).getConnection()) {
                    assertEquals(sandbox.database(), actual.getCatalog());
                    sandbox.verifyMarker(actual);
                }
                dataSource = sandbox.dataSource((url, user, password) -> {
                    assertFalse(url.contains("synthetic:other"));
                    independentOpenings.incrementAndGet();
                    Connection connection = DriverManager.getConnection(url, user, password);
                    lastConnection.set(connection);
                    return connection;
                });
                int beforeBadCredentials = sandbox.connectionAttempts();
                int independentBeforeCredentials = independentOpenings.get();
                assertThrows(SQLException.class, () -> dataSource.getConnection("other", "other"));
                assertEquals(beforeBadCredentials, sandbox.connectionAttempts());
                assertEquals(independentBeforeCredentials, independentOpenings.get());
                try (var connection = dataSource.getConnection();
                        var statement = connection.createStatement();
                        var rows = statement.executeQuery("SELECT 1")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                    String version = sandbox.verifyDatabaseIdentity(connection);
                     assertEquals(System.getProperty("nexo.test.postgres", "16.15"), version.split(" ", 2)[0]);
                    sandbox.verifyMarker(connection);
                    System.out.println("NEXO_POSTGRES_VERSION=" + version);
                }
                context.getEnvironment().getSystemProperties().put("spring.datasource.url", "jdbc:synthetic:other");
                int beforeMutation = sandbox.connectionAttempts();
                try {
                    assertThrows(IllegalStateException.class, dataSource::getConnection);
                    assertEquals(beforeMutation, sandbox.connectionAttempts());
                } finally {
                    context.getEnvironment().getSystemProperties().remove("spring.datasource.url");
                }
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                        "late-synthetic-config", java.util.Map.of(
                                "spring.datasource.url", "jdbc:synthetic:other",
                                "spring.flyway.url", "jdbc:synthetic:other")));
                try (var connection = dataSource.getConnection()) {
                    assertEquals(sandbox.database(), connection.getCatalog());
                } finally {
                    context.getEnvironment().getPropertySources().remove("late-synthetic-config");
                }
                try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                    statement.executeUpdate("UPDATE nexo_experimental_marker SET value = 'synthetic-wrong'");
                    assertThrows(SQLException.class, () -> sandbox.verifyMarker(connection));
                }
                int beforeWrongMarker = independentOpenings.get();
                assertEquals("Experimental marker mismatch",
                        assertThrows(SQLException.class, dataSource::getConnection).getMessage());
                assertEquals(beforeWrongMarker + 1, independentOpenings.get());
                assertTrue(lastConnection.get().isClosed());
            }
        }
        assertNotNull(id);
        int independentAfterClose = independentOpenings.get();
        assertThrows(IllegalStateException.class, dataSource::getConnection);
        assertEquals(independentAfterClose, independentOpenings.get());
    }
}
