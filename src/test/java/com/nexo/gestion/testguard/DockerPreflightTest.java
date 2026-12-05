package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DockerPreflightTest {
    public static void main(String[] args) throws Exception {
        try {
            PostgresSandbox.start();
            System.exit(2);
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().equals("External Docker configuration is prohibited: DOCKER_HOST")
                    || LocalDocker.FACTORY_ENTRIES.get() != 0 || PostgresSandbox.JDBC_OPENINGS.get() != 0) {
                System.exit(3);
            }
        }
    }

    @Test
    void rejectsInheritedRemoteHostWithoutTouchingListeningSocket() throws Exception {
        try (var socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            socket.setSoTimeout(1000);
            String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
            var child = new ProcessBuilder(javaExecutable, "-cp", System.getProperty("java.class.path"),
                    DockerPreflightTest.class.getName());
            child.environment().keySet().removeIf(k -> k.startsWith("DOCKER_") || k.startsWith("TESTCONTAINERS_"));
            child.environment().put("DOCKER_HOST", "tcp://127.0.0.1:" + socket.getLocalPort());
            child.redirectErrorStream(true);
            var process = child.start();
            assertTrue(process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
            assertThrows(java.net.SocketTimeoutException.class, socket::accept);
        }
    }
    @Test
    void rejectsSystemPropertyBeforeFactoryAndJdbc() {
        System.setProperty("docker.host", "tcp://not-local.invalid:2375");
        int docker = LocalDocker.FACTORY_ENTRIES.get(), jdbc = PostgresSandbox.JDBC_OPENINGS.get();
        try {
            var failure = assertThrows(IllegalStateException.class, PostgresSandbox::start);
            assertEquals("External Docker configuration is prohibited: docker.host", failure.getMessage());
            assertEquals(docker, LocalDocker.FACTORY_ENTRIES.get());
            assertEquals(jdbc, PostgresSandbox.JDBC_OPENINGS.get());
        } finally {
            System.clearProperty("docker.host");
        }
    }

    @Test
    void rejectsUserConfigBeforeFactoryAndJdbc(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve(".testcontainers.properties"),
                "docker.host=tcp://not-local.invalid:2375\n");
        String home = System.getProperty("user.home");
        System.setProperty("user.home", dir.toString());
        int docker = LocalDocker.FACTORY_ENTRIES.get(), jdbc = PostgresSandbox.JDBC_OPENINGS.get();
        try {
            var failure = assertThrows(IllegalStateException.class, PostgresSandbox::start);
            assertEquals("External Docker configuration is prohibited: docker.host", failure.getMessage());
            assertEquals(docker, LocalDocker.FACTORY_ENTRIES.get());
            assertEquals(jdbc, PostgresSandbox.JDBC_OPENINGS.get());
        } finally {
            System.setProperty("user.home", home);
        }
    }
}
