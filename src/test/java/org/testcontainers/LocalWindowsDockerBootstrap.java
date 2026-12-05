package org.testcontainers;

import com.github.dockerjava.api.model.Info;
import org.testcontainers.dockerclient.DockerClientProviderStrategy;
import org.testcontainers.dockerclient.TransportConfig;

/** Pins the 1.21.4 factory before it can run strategy discovery. */
public final class LocalWindowsDockerBootstrap {
    private LocalWindowsDockerBootstrap() { }

    private static final class LocalPipe extends DockerClientProviderStrategy {
        private Info info;

        @Override public String getDescription() { return "authorized local Windows Docker pipe"; }
        @Override public boolean allowUserOverrides() { return false; }
        @Override public TransportConfig getTransportConfig() {
            return TransportConfig.builder().dockerHost(java.net.URI.create("npipe:////./pipe/docker_engine")).build();
        }
        @Override
        public synchronized Info getInfo() {
            if (info == null) {
                info = getDockerClient().infoCmd().exec();
                if (!"linux".equals(info.getOsType())) {
                    throw new IllegalStateException("Only Linux containers are allowed");
                }
            }
            return info;
        }
    }

    public static synchronized void install() {
        DockerClientFactory factory = DockerClientFactory.instance();
        if (factory.strategy == null && factory.client == null) {
            factory.strategy = new LocalPipe();
        } else if (!(factory.strategy instanceof LocalPipe)) {
            throw new IllegalStateException("Docker factory initialized outside the local bootstrap");
        }
    }

    public static synchronized boolean installed() {
        return DockerClientFactory.instance().strategy instanceof LocalPipe;
    }
}
