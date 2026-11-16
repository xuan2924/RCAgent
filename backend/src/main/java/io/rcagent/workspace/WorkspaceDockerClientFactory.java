package io.rcagent.workspace;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.*;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import java.net.URI;
import java.time.Duration;
import java.util.function.Supplier;

/** Trusted control-plane configuration only; never passed to a data-plane container. No auto-pull. */
public final class WorkspaceDockerClientFactory implements Supplier<DockerClient> {
    private final URI host;
    public WorkspaceDockerClientFactory(String daemon) {
        host=URI.create(daemon);
        if(!java.util.Set.of("unix","npipe").contains(host.getScheme()) || host.getQuery()!=null || host.getFragment()!=null)
            throw new IllegalArgumentException("Only local trusted Docker daemon sockets are supported");
    }
    public DockerClient get() {
        var configuration=DefaultDockerClientConfig.createDefaultConfigBuilder().withDockerHost(host.toString()).build();
        var transport=new ApacheDockerHttpClient.Builder().dockerHost(host).sslConfig(configuration.getSSLConfig())
            .maxConnections(4).connectionTimeout(Duration.ofSeconds(2)).responseTimeout(Duration.ofSeconds(35)).build();
        return DockerClientImpl.getInstance(configuration,transport);
    }
}
