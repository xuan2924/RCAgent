package io.rcagent.workspace;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.*;
import io.rcagent.common.BusinessException;
import java.util.*;
import java.util.function.Supplier;
import org.slf4j.*;
import org.springframework.http.HttpStatus;

/** One approved target, proxy and isolated internal network per operation. No broad egress toggle. */
public final class DockerWorkspaceNetwork implements AutoCloseable {
    public record Lease(String networkId,String proxyUrl) {}
    private static final Logger log=LoggerFactory.getLogger(DockerWorkspaceNetwork.class);
    private final WorkspaceNetworkMapper mapper;
    private final WorkspaceNetworkPolicy policy;
    private final Supplier<DockerClient> clients;
    private final String image;
    private final java.util.function.Function<String,java.net.InetAddress[]> resolver;
    private final WorkspaceDockerCalls calls=new WorkspaceDockerCalls();
    public DockerWorkspaceNetwork(WorkspaceNetworkMapper mapper,WorkspaceNetworkPolicy policy,Supplier<DockerClient> clients,String image) {
        this(mapper,policy,clients,image,host -> {
            try { return java.net.InetAddress.getAllByName(host); }
            catch(java.net.UnknownHostException failed) { throw failure(); }
        });
    }
    DockerWorkspaceNetwork(WorkspaceNetworkMapper mapper,WorkspaceNetworkPolicy policy,Supplier<DockerClient> clients,String image,java.util.function.Function<String,java.net.InetAddress[]> resolver) {
        this.mapper=mapper; this.policy=policy; this.clients=clients; this.image=image; this.resolver=resolver;
    }
    public Lease open(UUID task,UUID run,UUID operation,String authority,Runnable active) {
        var target=policy.requireAllowed(authority);
        var labels=labels(task,run,operation);
        String networkName="rcagent-net-"+operation, proxyName="rcagent-proxy-"+operation;
        long deadline=WorkspaceDockerCalls.deadline(20);
        String pinned=calls.call(deadline,() -> WorkspaceNetworkPolicy.pinIpv4(resolver.apply(target.host())));
        active.run();
        if(mapper.reserve(operation,task,run,authority,pinned,networkName,proxyName)!=1) throw failure();
        DockerClient client=calls.call(deadline,clients::get);
        try {
            String version=calls.call(deadline,() -> client.versionCmd().exec().getVersion());
            if(version==null || Integer.parseInt(version.split("\\.")[0])<28) throw failure();
            active.run();
            if(mapper.beginNetwork(operation)!=1) throw failure();
            String network=calls.call(deadline,() -> client.createNetworkCmd().withName(networkName).withDriver("bridge").withInternal(true)
                .withEnableIpv6(false).withAttachable(false).withCheckDuplicate(true).withOptions(WorkspaceNetworkPolicy.internalNetworkOptions()).withLabels(labels).exec().getId());
            if(network==null || mapper.network(operation,network)!=1) throw failure();
            calls.call(deadline,() -> { requireNetwork(client,network,networkName,labels); return null; });
            var host=HostConfig.newHostConfig().withReadonlyRootfs(true).withPrivileged(false).withCapDrop(Capability.ALL)
                .withSecurityOpts(List.of("no-new-privileges")).withNetworkMode(network).withDns("127.0.0.1").withMemory(128L*1024*1024).withMemorySwap(128L*1024*1024)
                .withNanoCPUs(250_000_000L).withPidsLimit(32L).withPublishAllPorts(false)
                .withSysctls(Map.of("net.ipv4.ip_forward","0","net.ipv6.conf.all.forwarding","0"))
                .withTmpFs(Map.of("/tmp","rw,nosuid,nodev,size=16m,mode=1777")).withLogConfig(new LogConfig(LogConfig.LoggingType.NONE));
            var health=new HealthCheck().withTest(List.of("CMD","bash","-c",": </dev/tcp/127.0.0.1/3128"))
                .withInterval(1_000_000_000L).withTimeout(1_000_000_000L).withRetries(2);
            String imageId=calls.call(deadline,() -> client.inspectImageCmd(image).exec().getId());
            if(imageId==null || !imageId.startsWith("sha256:")) throw failure();
            active.run();
            if(mapper.beginProxy(operation)!=1) throw failure();
            String proxy=calls.call(deadline,() -> client.createContainerCmd(imageId).withName(proxyName).withLabels(labels).withUser("proxy")
                .withHostConfig(host).withHealthcheck(health).withEntrypoint("timeout","--signal=KILL","60s","/bin/sh","-c")
                .withCmd("printf '%s' \"$1\" > /tmp/squid.conf; printf '%s' \"$2\" > /tmp/hosts; exec /usr/sbin/squid -N -f /tmp/squid.conf","rcagent-proxy",WorkspaceNetworkPolicy.proxyConfiguration(target),pinned+" "+target.host()+"\n")
                .withEnv("PATH=/usr/sbin:/usr/bin:/bin","HOME=/tmp").exec().getId());
            if(proxy==null || mapper.proxy(operation,proxy)!=1) throw failure();
            calls.call(deadline,() -> { client.connectToNetworkCmd().withContainerId(proxy).withNetworkId("bridge").exec(); return null; });
            active.run(); calls.call(deadline,() -> { client.startContainerCmd(proxy).exec(); return null; });
            while(System.nanoTime()<deadline) {
                active.run();
                var inspected=calls.call(deadline,() -> client.inspectContainerCmd(proxy).exec());
                requireLabels(inspected.getConfig().getLabels(),labels);
                var state=inspected.getState();
                if(Boolean.FALSE.equals(state.getRunning())) throw failure();
                if(state.getHealth()!=null && "healthy".equals(state.getHealth().getStatus())) {
                    if(!proxy.equals(inspected.getId()) || !("/"+proxyName).equals(inspected.getName())) throw failure();
                    requireProxy(inspected.getHostConfig(),network);
                    var endpoints=inspected.getNetworkSettings().getNetworks();
                    if(endpoints==null || endpoints.size()!=2 || !endpoints.containsKey("bridge")) throw failure();
                    var internal=endpoints.get(networkName);
                    if(internal==null || !network.equals(internal.getNetworkID()) || internal.getIpAddress()==null || !internal.getIpAddress().matches("[0-9]+(?:\\.[0-9]+){3}")) throw failure();
                    calls.call(deadline,() -> { requireNetwork(client,network,networkName,labels); return null; });
                    if(mapper.state(operation,"ACTIVE")!=1) throw failure();
                    return new Lease(network,"http://"+internal.getIpAddress()+":3128");
                }
                Thread.sleep(100);
            }
            throw failure();
        } catch(Exception failed) {
            mapper.state(operation,"CLEANUP_PENDING");
            if(failed instanceof InterruptedException) Thread.currentThread().interrupt();
            throw failure();
        } finally { closeClient(client); }
    }
    public String expectedNetwork(UUID operation) {
        return mapper.find(operation).map(WorkspaceNetworkMapper.Row::networkId).orElse("none");
    }
    public boolean cleanup(UUID operation) {
        var found=mapper.find(operation);
        if(found.isEmpty() || found.get().state().equals("CLEANED")) return true;
        mapper.state(operation,"CLEANUP_PENDING");
        // Snapshot only after fencing all ALLOCATING-only creation-start transitions.
        var row=mapper.find(operation).orElseThrow(DockerWorkspaceNetwork::failure);
        if(row.state().equals("CLEANED")) return true;
        if(!row.state().equals("CLEANUP_PENDING")) return false;
        var expected=labels(row.taskId(),row.runId(),operation);
        long deadline=WorkspaceDockerCalls.deadline(8);
        DockerClient client=null;
        try {
            client=calls.call(deadline,clients::get); final DockerClient docker=client;
            calls.call(deadline,() -> {
                if(!row.proxyStarted()) return null;
                try {
                    var proxy=docker.inspectContainerCmd(row.proxyId()==null?row.proxyName():row.proxyId()).exec();
                    requireLabels(proxy.getConfig().getLabels(),expected);
                    if(!("/"+row.proxyName()).equals(proxy.getName())) throw failure();
                    if(row.proxyId()==null && mapper.proxy(operation,proxy.getId())!=1) throw failure();
                    docker.removeContainerCmd(proxy.getId()).withForce(true).withRemoveVolumes(false).exec();
                } catch(NotFoundException absent) { if(row.proxyId()==null) throw failure(); }
                return null;
            });
            calls.call(deadline,() -> {
                if(!row.networkStarted()) return null;
                try {
                    var network=docker.inspectNetworkCmd().withNetworkId(row.networkId()==null?row.networkName():row.networkId()).exec();
                    requireNetwork(network,row.networkName(),expected);
                    if(row.networkId()==null && mapper.network(operation,network.getId())!=1) throw failure();
                    docker.removeNetworkCmd(network.getId()).exec();
                } catch(NotFoundException absent) { if(row.networkId()==null) throw failure(); }
                return null;
            });
            return mapper.state(operation,"CLEANED")==1;
        } catch(RuntimeException failed) {
            log.warn("Workspace network cleanup pending for {} ({})",operation,failed.getClass().getSimpleName()); return false;
        } finally { if(client!=null) closeClient(client); }
    }
    public Optional<WorkspaceNetworkMapper.Row> pending(UUID task,UUID run) { return mapper.pending(task,run); }
    private static Map<String,String> labels(UUID task,UUID run,UUID operation) {
        return Map.of("io.rcagent.owner","workspace-network","io.rcagent.task",task.toString(),"io.rcagent.run",run.toString(),"io.rcagent.operation",operation.toString());
    }
    private static void requireNetwork(DockerClient client,String id,String name,Map<String,String> labels) {
        var network=client.inspectNetworkCmd().withNetworkId(id).exec();
        if(!id.equals(network.getId())) throw failure();
        requireNetwork(network,name,labels);
    }
    private static void requireNetwork(Network network,String name,Map<String,String> labels) {
        requireLabels(network.getLabels(),labels);
        if(!name.equals(network.getName()) || !"bridge".equals(network.getDriver()) || !Boolean.TRUE.equals(network.getInternal())
            || Boolean.TRUE.equals(network.getEnableIPv6()) || network.getOptions()==null
            || !WorkspaceNetworkPolicy.internalNetworkOptions().entrySet().stream().allMatch(entry -> entry.getValue().equals(network.getOptions().get(entry.getKey())))) throw failure();
    }
    private static void requireProxy(HostConfig host,String network) {
        if(host==null || !network.equals(host.getNetworkMode()) || !Boolean.TRUE.equals(host.getReadonlyRootfs())
            || Boolean.TRUE.equals(host.getPrivileged()) || Boolean.TRUE.equals(host.getPublishAllPorts())
            || host.getBinds()!=null && host.getBinds().length!=0 || host.getVolumesFrom()!=null && host.getVolumesFrom().length!=0
            || !Objects.equals(host.getMemory(),128L*1024*1024) || !Objects.equals(host.getMemorySwap(),128L*1024*1024)
            || !Objects.equals(host.getPidsLimit(),32L) || !Objects.equals(host.getNanoCPUs(),250_000_000L)
            || !Map.of("net.ipv4.ip_forward","0","net.ipv6.conf.all.forwarding","0").equals(host.getSysctls())
            || !List.of("no-new-privileges").equals(host.getSecurityOpts()) || !Arrays.equals(host.getDns(),new String[]{"127.0.0.1"})
            || host.getCapDrop()==null || !Set.of(host.getCapDrop()).equals(Set.of(Capability.ALL))
            || host.getCapAdd()!=null && host.getCapAdd().length!=0) throw failure();
    }
    private static void requireLabels(Map<String,String> actual,Map<String,String> expected) {
        if(actual==null || !expected.entrySet().stream().allMatch(entry -> entry.getValue().equals(actual.get(entry.getKey())))) throw failure();
    }
    private void closeClient(DockerClient client) {
        boolean interrupted=Thread.interrupted();
        try { calls.call(WorkspaceDockerCalls.deadline(2),() -> { client.close(); return null; }); }
        catch(RuntimeException ignored) { log.warn("Workspace network client close pending"); }
        finally { if(interrupted) Thread.currentThread().interrupt(); }
    }
    public void close() { calls.close(); }
    private static BusinessException failure() { return new BusinessException("WORKSPACE_NETWORK_UNAVAILABLE","按目标联网资源未就绪或身份/隔离策略不符；不开放普通外网",HttpStatus.CONFLICT); }
}
