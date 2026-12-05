package com.nexo.gestion.testguard;

import java.net.URI;
import java.util.Set;
import java.util.Properties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.Locale;

/** The experimental runner deliberately supports only local Docker endpoints. */
final class LocalDocker {
    static final java.util.concurrent.atomic.AtomicInteger FACTORY_ENTRIES = new java.util.concurrent.atomic.AtomicInteger();
    private static final String STRATEGY = "org.testcontainers.dockerclient.NpipeSocketClientProviderStrategy";
    private static final Set<String> LOCAL_ENDPOINTS = Set.of(
            "unix:///var/run/docker.sock",
            "npipe:////./pipe/docker_engine",
            "npipe:////./pipe/dockerDesktopLinuxEngine");

    static void verify(String hostOverride, URI daemon) {
        if (hostOverride != null && !hostOverride.isBlank()) {
            throw new IllegalStateException("TESTCONTAINERS_HOST_OVERRIDE is not allowed");
        }
        if (daemon == null || !LOCAL_ENDPOINTS.contains(daemon.toString())) {
            throw new IllegalStateException("Docker daemon is not an approved local endpoint");
        }
    }

    static void bootstrap() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            throw new IllegalStateException("Only the Windows local Docker runner is authorized");
        }
        for (String key : System.getenv().keySet()) {
            String upper = key.toUpperCase(Locale.ROOT);
            if (upper.startsWith("DOCKER_") || upper.startsWith("TESTCONTAINERS_")) {
                if (upper.equals("TESTCONTAINERS_HOST_OVERRIDE")) {
                    throw new IllegalStateException("TESTCONTAINERS_HOST_OVERRIDE is not allowed");
                }
                throw new IllegalStateException("External Docker configuration is prohibited: " + key);
            }
        }
        for (String key : System.getProperties().stringPropertyNames()) {
            String lower = key.toLowerCase(Locale.ROOT);
            if (lower.startsWith("docker.") || lower.startsWith("testcontainers.")) {
                throw new IllegalStateException("External Docker configuration is prohibited: " + key);
            }
        }
        try {
            Path userConfig = Path.of(System.getProperty("user.home"), ".testcontainers.properties");
            if (Files.exists(userConfig)) {
                try (var stream = Files.newInputStream(userConfig)) { checkProperties(stream); }
            }
            var resources = LocalDocker.class.getClassLoader().getResources("testcontainers.properties");
            while (resources.hasMoreElements()) {
                try (var stream = resources.nextElement().openStream()) { checkProperties(stream); }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot verify Docker configuration", e);
        }
        FACTORY_ENTRIES.incrementAndGet();
        org.testcontainers.LocalWindowsDockerBootstrap.install();
    }

    private static void checkProperties(java.io.InputStream input) throws IOException {
        Properties properties = new Properties();
        properties.load(input);
        for (String key : properties.stringPropertyNames()) {
            if (!key.equals("docker.client.strategy") || !STRATEGY.equals(properties.getProperty(key))) {
                throw new IllegalStateException("External Docker configuration is prohibited: " + key);
            }
        }
    }
}
