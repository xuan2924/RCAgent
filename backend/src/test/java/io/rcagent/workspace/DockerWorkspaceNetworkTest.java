package io.rcagent.workspace;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.*;
import com.github.dockerjava.api.model.*;
import java.net.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DockerWorkspaceNetworkTest {
    @Test void unapprovedTargetNeverResolvesOrTouchesDockerOrPersistence() {
        var mapper=mock(WorkspaceNetworkMapper.class);
        try(var adapter=new DockerWorkspaceNetwork(mapper,new WorkspaceNetworkPolicy(Set.of()),() -> { throw new AssertionError("Docker touched"); },"image",host -> { throw new AssertionError("DNS touched"); })) {
            assertThatThrownBy(() -> adapter.open(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"docs.example.org:443",() -> {})).extracting("code").isEqualTo("WORKSPACE_NETWORK_DENIED");
        }
        verifyNoInteractions(mapper);
    }
    @Test void approvedTargetCreatesInspectedIsolatedNetworkAndPinnedProxyThenDeletesExactResources() throws Exception {
        var f=new Fixture();
        try(var adapter=f.adapter()) {
            var lease=adapter.open(f.task,f.run,f.operation,"docs.example.org:443",() -> {});
            assertThat(lease.networkId()).isEqualTo("network-id"); assertThat(lease.proxyUrl()).isEqualTo("http://172.30.0.2:3128");
            verify(f.createNetwork).withInternal(true); verify(f.createNetwork).withOptions(WorkspaceNetworkPolicy.internalNetworkOptions());
            verify(f.createProxy).withCmd(anyString(),eq("rcagent-proxy"),contains("dstdomain -n docs.example.org"),eq("8.8.8.8 docs.example.org\n"));
            assertThat(f.host.get().getDns()).containsExactly("127.0.0.1"); assertThat(f.host.get().getSysctls()).containsEntry("net.ipv4.ip_forward","0");
            assertThat(adapter.cleanup(f.operation)).isTrue();
            var order=inOrder(f.mapper,f.createNetwork,f.createProxy);
            order.verify(f.mapper).reserve(f.operation,f.task,f.run,"docs.example.org:443","8.8.8.8",f.networkName,f.proxyName);
            order.verify(f.createNetwork).exec(); order.verify(f.mapper).network(f.operation,"network-id");
            order.verify(f.createProxy).exec(); order.verify(f.mapper).proxy(f.operation,"proxy-id");
            verify(f.docker.removeContainerCmd("proxy-id").withForce(true).withRemoveVolumes(false)).exec();
            verify(f.docker.removeNetworkCmd("network-id")).exec();
            assertThat(f.row.get().state()).isEqualTo("CLEANED");
        }
    }
    @Test void daemonWithoutEffectiveIsolatedModeNeverCreatesProxy() throws Exception {
        var f=new Fixture(); when(f.network.getOptions()).thenReturn(Map.of());
        try(var adapter=f.adapter()) {
            assertThatThrownBy(() -> adapter.open(f.task,f.run,f.operation,"docs.example.org:443",() -> {})).extracting("code").isEqualTo("WORKSPACE_NETWORK_UNAVAILABLE");
            verify(f.createProxy,never()).exec(); assertThat(f.row.get().state()).isEqualTo("CLEANUP_PENDING");
            assertThat(adapter.cleanup(f.operation)).isFalse(); // Isolation mismatch must still prevent deleting a resource of unknown policy.
            when(f.network.getOptions()).thenReturn(WorkspaceNetworkPolicy.internalNetworkOptions());
            assertThat(adapter.cleanup(f.operation)).isTrue(); // Proxy creation was never attempted, so known network cleanup can finish.
        }
    }
    @Test void cleanupRereadsCreationFlagsAfterFenceWhenCreatorWinsTheRace() throws Exception {
        var f=new Fixture(); f.row.set(f.record(null,null,"ALLOCATING"));
        when(f.mapper.state(f.operation,"CLEANUP_PENDING")).thenAnswer(call -> {
            // Creation started after the first read but before the cleanup fence committed.
            f.networkStarted=true; f.proxyStarted=true; f.row.set(f.record(null,null,"CLEANUP_PENDING")); return 1;
        });
        when(f.docker.inspectContainerCmd(f.proxyName).exec()).thenThrow(new com.github.dockerjava.api.exception.NotFoundException("late create"));
        try(var adapter=f.adapter()) { assertThat(adapter.cleanup(f.operation)).isFalse(); }
        verify(f.mapper,never()).state(f.operation,"CLEANED");
    }
    @Test void cleanupFenceWinsBeforeSubmissionAndPreventsLateStart() throws Exception {
        var f=new Fixture(); f.row.set(f.record(null,null,"ALLOCATING"));
        try(var adapter=f.adapter()) { assertThat(adapter.cleanup(f.operation)).isTrue(); }
        assertThat(f.mapper.beginNetwork(f.operation)).isZero(); assertThat(f.mapper.beginProxy(f.operation)).isZero();
        verify(f.createNetwork,never()).exec(); verify(f.createProxy,never()).exec();
    }
    @Test void uncertainNameAbsenceCannotDeclareNetworkCleaned() throws Exception {
        var f=new Fixture(); f.networkStarted=true; f.proxyStarted=true; f.row.set(f.record(null,null,"CLEANUP_PENDING"));
        when(f.docker.inspectContainerCmd(f.proxyName).exec()).thenThrow(new com.github.dockerjava.api.exception.NotFoundException("not visible"));
        try(var adapter=f.adapter()) { assertThat(adapter.cleanup(f.operation)).isFalse(); }
        verify(f.mapper,never()).state(f.operation,"CLEANED");
    }
    static final class Fixture {
        final UUID task=UUID.randomUUID(),run=UUID.randomUUID(),operation=UUID.randomUUID();
        final String networkName="rcagent-net-"+operation,proxyName="rcagent-proxy-"+operation;
        final DockerClient docker=mock(DockerClient.class,RETURNS_DEEP_STUBS);
        final WorkspaceNetworkMapper mapper=mock(WorkspaceNetworkMapper.class);
        final CreateNetworkCmd createNetwork=mock(CreateNetworkCmd.class,RETURNS_SELF);
        final CreateContainerCmd createProxy=mock(CreateContainerCmd.class,RETURNS_SELF);
        final Network network=mock(Network.class);
        final AtomicReference<HostConfig> host=new AtomicReference<>();
        final AtomicReference<WorkspaceNetworkMapper.Row> row=new AtomicReference<>();
        final InetAddress address;
        boolean networkStarted,proxyStarted;
        Fixture() throws Exception {
            address=InetAddress.getByAddress(new byte[]{8,8,8,8});
            when(mapper.reserve(any(),any(),any(),anyString(),anyString(),anyString(),anyString())).thenAnswer(call -> { row.set(record(null,null,"ALLOCATING")); return 1; });
            when(mapper.beginNetwork(operation)).thenAnswer(call -> { if(!row.get().state().equals("ALLOCATING")) return 0; networkStarted=true; row.set(record(row.get().networkId(),row.get().proxyId(),row.get().state())); return 1; });
            when(mapper.beginProxy(operation)).thenAnswer(call -> { if(!row.get().state().equals("ALLOCATING")) return 0; proxyStarted=true; row.set(record(row.get().networkId(),row.get().proxyId(),row.get().state())); return 1; });
            when(mapper.network(any(),anyString())).thenAnswer(call -> { row.set(record(call.getArgument(1),row.get().proxyId(),row.get().state())); return 1; });
            when(mapper.proxy(any(),anyString())).thenAnswer(call -> { row.set(record(row.get().networkId(),call.getArgument(1),row.get().state())); return 1; });
            when(mapper.state(any(),anyString())).thenAnswer(call -> { row.set(record(row.get().networkId(),row.get().proxyId(),call.getArgument(1))); return 1; });
            when(mapper.find(operation)).thenAnswer(call -> Optional.ofNullable(row.get()));
            when(docker.versionCmd().exec().getVersion()).thenReturn("28.0.0");
            when(docker.createNetworkCmd()).thenReturn(createNetwork);
            var createdNetwork=mock(CreateNetworkResponse.class); when(createdNetwork.getId()).thenReturn("network-id"); when(createNetwork.exec()).thenReturn(createdNetwork);
            var labels=Map.of("io.rcagent.owner","workspace-network","io.rcagent.task",task.toString(),"io.rcagent.run",run.toString(),"io.rcagent.operation",operation.toString());
            when(network.getId()).thenReturn("network-id"); when(network.getName()).thenReturn(networkName); when(network.getDriver()).thenReturn("bridge");
            when(network.getInternal()).thenReturn(true); when(network.getEnableIPv6()).thenReturn(false); when(network.getLabels()).thenReturn(labels); when(network.getOptions()).thenReturn(WorkspaceNetworkPolicy.internalNetworkOptions());
            when(docker.inspectNetworkCmd().withNetworkId("network-id").exec()).thenReturn(network);
            when(docker.inspectImageCmd("image").exec().getId()).thenReturn("sha256:proxy"); when(docker.createContainerCmd("sha256:proxy")).thenReturn(createProxy);
            var createdProxy=mock(CreateContainerResponse.class); when(createdProxy.getId()).thenReturn("proxy-id"); when(createProxy.exec()).thenReturn(createdProxy);
            when(createProxy.withHostConfig(any())).thenAnswer(call -> { host.set(call.getArgument(0)); return createProxy; });
            var inspected=mock(InspectContainerResponse.class,RETURNS_DEEP_STUBS);
            when(inspected.getId()).thenReturn("proxy-id"); when(inspected.getName()).thenReturn("/"+proxyName); when(inspected.getConfig().getLabels()).thenReturn(labels);
            when(inspected.getState().getRunning()).thenReturn(true); when(inspected.getState().getHealth().getStatus()).thenReturn("healthy"); when(inspected.getHostConfig()).thenAnswer(call -> host.get());
            when(inspected.getNetworkSettings().getNetworks()).thenReturn(Map.of(networkName,new ContainerNetwork().withNetworkID("network-id").withIpv4Address("172.30.0.2"),"bridge",new ContainerNetwork()));
            when(docker.inspectContainerCmd("proxy-id").exec()).thenReturn(inspected);
        }
        WorkspaceNetworkMapper.Row record(String network,String proxy,String state) { return new WorkspaceNetworkMapper.Row(operation,task,run,"docs.example.org:443","8.8.8.8",networkName,network,networkStarted,proxyName,proxy,proxyStarted,state,Instant.EPOCH); }
        DockerWorkspaceNetwork adapter() { return new DockerWorkspaceNetwork(mapper,new WorkspaceNetworkPolicy(Set.of("docs.example.org:443")),() -> docker,"image",host -> new InetAddress[]{address}); }
    }
}
