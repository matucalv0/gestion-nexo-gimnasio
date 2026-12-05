package com.nexo.gestion.testguard;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import javax.sql.DataSource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Test-only capability, bound to one newly-created container and owner thread.
 * No PostgreSQL JDBC readiness probe is used before the provenance check.
 */
final class PostgresSandbox implements AutoCloseable {
    static final String IMAGE_ID = "sha256:ca0bd484cb98bf4b24eb1010e73fb3fcbd6714d240fbc1a10eea5b7dbecb641d";
    private static final ThreadLocal<PostgresSandbox> ACTIVE = new ThreadLocal<>();
    static final AtomicInteger JDBC_OPENINGS = new AtomicInteger();
    private final GenericContainer<?> container;
    private final String containerId;
    private final String url;
    private final String expectedNonce;
    private final String expectedDatabase;
    private final String expectedUser;
    private final String expectedPassword;
    private final AtomicInteger connectionAttempts = new AtomicInteger();
    private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock(true);
    private volatile boolean closed;
    private volatile boolean markerReady;
    private volatile ConfigurableEnvironment activeEnvironment;

    static PostgresSandbox start() {
        if (current() != null) throw new IllegalStateException("A sandbox is already active");
        return create();
    }

    private static PostgresSandbox create() {
        verifyLocalDocker();
        var image = DockerClientFactory.instance().client().inspectImageCmd("postgres:16").exec();
        if (!IMAGE_ID.equals(image.getId())) {
            throw new IllegalStateException("Unexpected PostgreSQL image");
        }
        String nonce = UUID.randomUUID().toString();
        String database = "nexo_" + UUID.randomUUID().toString().replace("-", "");
        String user = "u_" + UUID.randomUUID().toString().replace("-", "");
        String password = UUID.randomUUID().toString() + UUID.randomUUID();
        var container = new GenericContainer<>(DockerImageName.parse("postgres:16"))
                .withEnv("POSTGRES_DB", database)
                .withEnv("POSTGRES_USER", user)
                .withEnv("POSTGRES_PASSWORD", password)
                .withLabel("nexo.experimental.run", nonce)
                .withExposedPorts(5432)
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2))
                .withReuse(false);
        try {
            container.start();
            return new PostgresSandbox(container, nonce, database, user, password);
        } catch (RuntimeException e) {
            container.stop();
            throw e;
        }
    }

    private PostgresSandbox(GenericContainer<?> container, String nonce, String database, String user, String password) {
        this.container = container;
        this.containerId = container.getContainerId();
        this.url = "jdbc:postgresql://127.0.0.1:" + container.getMappedPort(5432) + "/" + database
                + "?connectTimeout=5&socketTimeout=10&options=-c%20statement_timeout%3D5000%20-c%20lock_timeout%3D3000";
        this.expectedNonce = nonce;
        this.expectedDatabase = database;
        this.expectedUser = user;
        this.expectedPassword = password;
        verifyContainer();
    }

    static PostgresSandbox current() {
        var current = ACTIVE.get();
        if (current != null && current.closed) {
            ACTIVE.remove();
            return null;
        }
        return current;
    }

    private static void verifyLocalDocker() {
        LocalDocker.bootstrap();
        LocalDocker.verify(System.getenv("TESTCONTAINERS_HOST_OVERRIDE"),
                DockerClientFactory.instance().getTransportConfig().getDockerHost());
    }

    void activate() {
        if (current() != null) throw new IllegalStateException("A sandbox is already active");
        if (!markerReady) throw new IllegalStateException("Experimental marker is not initialized");
        verifyContainer();
        ACTIVE.set(this);
    }

    void verifyEnvironment(ConfigurableEnvironment environment) {
        verifyContainer();
        for (var source : environment.getPropertySources()) {
            if (!(source instanceof EnumerablePropertySource<?> enumerable)) continue;
            if (!source.getName().equals("systemEnvironment")
                    && !source.getName().equals("systemProperties")
                    && !source.getName().equals("commandLineArgs")) continue;
            for (String key : enumerable.getPropertyNames()) {
                String normalized = key.toLowerCase(Locale.ROOT).replace('_', '.').replace('-', '.');
                if (normalized.startsWith("db.") || normalized.startsWith("spring.datasource.")
                        || normalized.startsWith("spring.flyway.") || normalized.startsWith("pg")) {
                    throw new IllegalStateException("External database configuration is prohibited");
                }
            }
        }
        activeEnvironment = environment;
    }

    private void verifyContainer() {
        verifyContainer(java.util.function.UnaryOperator.identity());
    }

    private void verifyContainer(java.util.function.UnaryOperator<SandboxIdentity.State> inspectionProbe) {
        verifyLocalDocker();
        if (closed || containerId == null || !container.isRunning()) {
            throw new IllegalStateException("Experimental container is unavailable");
        }
        var inspected = DockerClientFactory.instance().client().inspectContainerCmd(containerId).exec();
        var ports = inspected.getNetworkSettings().getPorts().getBindings()
                .get(new com.github.dockerjava.api.model.ExposedPort(5432));
        String expectedPort = Integer.toString(container.getMappedPort(5432));
        String actualPort = ports == null ? null : java.util.Arrays.stream(ports)
                .map(p -> p.getHostPortSpec()).filter(expectedPort::equals).findFirst().orElse(null);
        var expected = new SandboxIdentity.State(containerId, IMAGE_ID, expectedNonce, expectedPort, true);
        var actual = new SandboxIdentity.State(inspected.getId(), inspected.getImageId(),
                inspected.getConfig().getLabels().get("nexo.experimental.run"),
                actualPort, Boolean.TRUE.equals(inspected.getState().getRunning()));
        SandboxIdentity.verify(expected, actual, closed);
        SandboxIdentity.verify(expected, inspectionProbe.apply(actual), closed);
    }

    DataSource dataSource() {
        return dataSource(DriverManager::getConnection);
    }

    @FunctionalInterface
    interface JdbcOpener {
        Connection open(String url, String username, String password) throws SQLException;
    }

    DataSource dataSource(JdbcOpener opener) {
        return dataSource(opener, java.util.function.UnaryOperator.identity());
    }

    DataSource dataSource(JdbcOpener opener,
            java.util.function.UnaryOperator<SandboxIdentity.State> inspectionProbe) {
        return new AbstractDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                lifecycle.readLock().lock();
                try {
                    Connection connection = SandboxIdentity.openAfterVerification(() -> {
                        verifyContainer(inspectionProbe);
                        if (activeEnvironment != null) verifyEnvironment(activeEnvironment);
                    }, () -> {
                         connectionAttempts.incrementAndGet();
                         JDBC_OPENINGS.incrementAndGet();
                        return opener.open(url, expectedUser, expectedPassword);
                    });
                    try {
                        verifyDatabaseIdentity(connection);
                        if (markerReady) verifyMarker(connection);
                        return connection;
                    } catch (SQLException | RuntimeException e) {
                        connection.close();
                        throw e;
                    }
                } finally {
                    lifecycle.readLock().unlock();
                }
            }

            @Override
            public Connection getConnection(String username, String suppliedPassword) throws SQLException {
                if (!expectedUser.equals(username) || !expectedPassword.equals(suppliedPassword)) {
                    throw new SQLException("Credentials do not match sandbox");
                }
                return getConnection();
            }
        };
    }

    void initializeMarker() throws SQLException {
        try (Connection c = dataSource().getConnection(); Statement s = c.createStatement()) {
            verifyDatabaseIdentity(c);
            s.execute("CREATE TABLE nexo_experimental_marker (value text NOT NULL)");
            try (var insert = c.prepareStatement("INSERT INTO nexo_experimental_marker VALUES (?)")) {
                insert.setString(1, expectedNonce);
                insert.executeUpdate();
            }
            markerReady = true;
        }
    }

    String verifyDatabaseIdentity(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
                var rows = s.executeQuery("SELECT current_database(), current_user, current_setting('server_version')")) {
            if (!rows.next() || !expectedDatabase.equals(rows.getString(1))
                    || !expectedUser.equals(rows.getString(2))) {
                throw new SQLException("Experimental database identity mismatch");
            }
            return rows.getString(3);
        }
    }

    void verifyMarker(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); var rows = s.executeQuery("SELECT value FROM nexo_experimental_marker")) {
            if (!rows.next() || !expectedNonce.equals(rows.getString(1)) || rows.next()) {
                throw new SQLException("Experimental marker mismatch");
            }
        }
    }

    String database() { return expectedDatabase; }
    String user() { return expectedUser; }
    String id() { return containerId; }
    int connectionAttempts() { return connectionAttempts.get(); }
    boolean isCloseQueued(Thread thread) { return lifecycle.hasQueuedThread(thread); }

    @Override
    public void close() {
        lifecycle.writeLock().lock();
        try {
            if (current() == this) ACTIVE.remove();
            closed = true;
            container.stop();
        } finally {
            lifecycle.writeLock().unlock();
        }
    }
}
