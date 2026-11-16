package io.rcagent.workspace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.*;
import io.rcagent.common.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.slf4j.*;
import org.springframework.http.HttpStatus;

/** Docker-only adapter; not registered until durable volumes/materials/lifecycle orchestration is supplied. */
public final class DockerWorkspaceExecutor implements WorkspaceExecutor, AutoCloseable {
    private static final Logger log=LoggerFactory.getLogger(DockerWorkspaceExecutor.class);
    private final Supplier<DockerClient> clients;
    private final WorkspaceResourceJournal resources;
    private final String image;
    private final ObjectMapper json;
    private final DockerWorkspaceNetwork networks;
    private final Semaphore permits=new Semaphore(2);
    private final WorkspaceDockerCalls calls=new WorkspaceDockerCalls();
    public void close() { calls.close(); }
    public DockerWorkspaceExecutor(Supplier<DockerClient> clients,WorkspaceResourceJournal resources,String image,ObjectMapper json) {
        this(clients,resources,image,json,null);
    }
    public DockerWorkspaceExecutor(Supplier<DockerClient> clients,WorkspaceResourceJournal resources,String image,ObjectMapper json,DockerWorkspaceNetwork networks) {
        this.networks=networks;
        this.clients=Objects.requireNonNull(clients); this.resources=Objects.requireNonNull(resources);
        if(image==null || image.isBlank()) throw new IllegalArgumentException("Workspace image required");
        this.image=image; this.json=json;
    }
    public Result execute(UUID task,UUID run,UUID operation,WorkspaceOperation request,Runnable active) {
        active.run();
        if(!permits.tryAcquire()) throw failure("WORKSPACE_BUSY");
        var spec=new WorkspaceContainerSpec(task,run);
        String name="rcagent-job-"+operation, id=null, networkMode="none";
        var labels=new HashMap<>(spec.labels()); labels.put("io.rcagent.operation",operation.toString());
        var output=new WorkspaceOutput(WorkspaceContainerSpec.OUTPUT_BYTES);
        boolean cleaned=false, incomplete=false;
        Integer exit=null; String termination="UNCERTAIN";
        DockerClient docker=null;
        try {
            String encoded=json.writeValueAsString(request.helperRequest());
            // Reservation records the exact name before creation, including an uncertain creation response.
            resources.reserve(task,run,operation,name);
            var host=spec.offlineJob();
            var environment=new ArrayList<>(List.of("PATH=/usr/local/bin:/usr/bin:/bin","HOME=/tmp","LANG=C.UTF-8"));
            if(request.networkTarget()!=null) {
                if(networks==null) throw failure("WORKSPACE_NETWORK_UNAVAILABLE");
                var lease=networks.open(task,run,operation,request.networkTarget(),active);
                networkMode=lease.networkId(); host.withNetworkMode(networkMode).withDns("127.0.0.1");
                environment.addAll(List.of("HTTP_PROXY="+lease.proxyUrl(),"HTTPS_PROXY="+lease.proxyUrl(),"http_proxy="+lease.proxyUrl(),"https_proxy="+lease.proxyUrl(),"NO_PROXY=","no_proxy="));
            }
            final String jobNetwork=networkMode;
            long setupDeadline=WorkspaceDockerCalls.deadline(10);
            final DockerClient client=calls.call(setupDeadline,clients::get);
            docker=client;
            calls.call(setupDeadline,() -> { requireVolume(client,spec,true); requireVolume(client,spec,false); return null; });
            String imageId=calls.call(setupDeadline,() -> client.inspectImageCmd(image).exec().getId());
            if(imageId==null || !imageId.startsWith("sha256:")) throw failure("WORKSPACE_IMAGE_INVALID");
            active.run();
            resources.beginCreate(operation);
            id=calls.call(setupDeadline,() -> client.createContainerCmd(imageId).withName(name).withLabels(labels).withHostConfig(host)
                .withUser("0:0").withWorkingDir("/artifacts").withTty(false).withAttachStdout(true).withAttachStderr(true)
                .withStdinOpen(false).withEntrypoint(spec.command(encoded,request.seconds())).withCmd(List.of())
                .withEnv(environment).exec().getId());
            if(id==null || id.isBlank()) throw failure("WORKSPACE_CREATE_UNCERTAIN");
            resources.created(operation,id);
            // Creation may auto-create missing named volumes. Recheck exact quotas/options before any untrusted process starts.
            final String container=id;
            calls.call(setupDeadline,() -> { requireVolume(client,spec,true); requireVolume(client,spec,false); return requireContainer(client,container,spec,operation,jobNetwork); });
            var stream=new ResultCallback.Adapter<Frame>() {
                @Override public void onNext(Frame frame) {
                    output.append(frame.getStreamType()==StreamType.STDERR,frame.getPayload());
                }
            };
            try {
                calls.call(setupDeadline,() -> client.attachContainerCmd(container).withStdOut(true).withStdErr(true).withFollowStream(true).withLogs(false).exec(stream));
                active.run();
                long deadline=WorkspaceDockerCalls.deadline(request.seconds());
                calls.call(deadline,() -> { client.startContainerCmd(container).exec(); return null; });
                while(true) {
                    active.run();
                    if(output.overflowed()) { termination="OUTPUT_LIMIT"; break; }
                    if(System.nanoTime()>=deadline) { termination="TIMEOUT"; break; }
                    var state=calls.call(deadline,() -> client.inspectContainerCmd(container).exec().getState());
                    if(Boolean.FALSE.equals(state.getRunning())) {
                        Long code=state.getExitCodeLong(); exit=code==null?null:Math.toIntExact(code);
                        termination=Boolean.TRUE.equals(state.getOOMKilled())?"MEMORY_LIMIT":"EXITED";
                        if(!stream.awaitCompletion(1,TimeUnit.SECONDS)) { incomplete=true; termination="OUTPUT_INCOMPLETE"; }
                        if(output.overflowed()) termination="OUTPUT_LIMIT";
                        break;
                    }
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    Thread.sleep(50);
                }
            } finally {
                boolean interrupted=Thread.interrupted();
                try { calls.call(WorkspaceDockerCalls.deadline(2),() -> { stream.close(); return null; }); }
                finally { if(interrupted) Thread.currentThread().interrupt(); }
            }
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt(); termination="INTERRUPTED";
        } catch(JsonProcessingException invalid) {
            termination="INPUT_INVALID";
        } catch(Exception problem) {
            termination=problem instanceof BusinessException business && business.code().matches("[A-Z0-9_]{1,64}")?business.code():"EXECUTION_UNCERTAIN";
            log.warn("Workspace operation {} stopped ({})",operation,termination);
        } finally {
            // Clearing interruption is limited to bounded cleanup; restore it before returning to the worker.
            boolean interrupted=Thread.interrupted();
            try {
                if(docker!=null && id!=null) {
                    final DockerClient cleanupClient=docker; final String container=id, cleanupNetwork=networkMode;
                    calls.call(WorkspaceDockerCalls.deadline(3),() -> {
                        requireContainer(cleanupClient,container,spec,operation,cleanupNetwork);
                        cleanupClient.removeContainerCmd(container).withForce(true).withRemoveVolumes(false).exec(); return null;
                    });
                    cleaned=true;
                }
            } catch(Exception cleanup) {
                log.warn("Workspace cleanup pending for {} ({})",operation,cleanup.getClass().getSimpleName());
            }
            try {
                if(networks!=null && !networks.cleanup(operation)) cleaned=false;
                if(cleaned) resources.cleaned(operation,id); else resources.cleanupPending(operation,id);
            }
            finally {
                if(docker!=null) try {
                    final DockerClient closing=docker;
                    calls.call(WorkspaceDockerCalls.deadline(2),() -> { closing.close(); return null; });
                } catch(RuntimeException close) { log.warn("Workspace client close pending for {}",operation); }
                permits.release();
                if(interrupted) Thread.currentThread().interrupt();
            }
        }
        var captured=output.snapshot();
        String stdout=request.kind()==WorkspaceOperation.Kind.READ?WorkspaceReadRedaction.sanitize(captured.stdout(),json):ObservationRedaction.redact(captured.stdout());
        boolean redactionLimit=stdout.length()>8192;
        if(redactionLimit) stdout=stdout.substring(0,8192);
        return new Result(exit,stdout,ObservationRedaction.redact(captured.stderr()),captured.truncated() || incomplete || redactionLimit || !Set.of("EXITED","MEMORY_LIMIT").contains(termination),termination,cleaned);
    }
    /** Retry only an exact durable reservation, never enumerate/delete containers by prefix. */
    public boolean cleanupRegistered(WorkspaceMapper.Row row) {
        if(row.containerName()==null || !row.containerName().equals("rcagent-job-"+row.id())) return false;
        long deadline=WorkspaceDockerCalls.deadline(5);
        DockerClient client=null;
        try {
            // This CAS fences beginCreate; a lost race follows normal identity cleanup.
            // Networks remain independently pending even after a never-submitted job is closed.
            if(resources.cleanUnstarted(row.id())) return networks==null || networks.cleanup(row.id());
            client=calls.call(deadline,clients::get); final DockerClient docker=client;
            String id;
            try {
                var actual=calls.call(deadline,() -> docker.inspectContainerCmd(row.containerId()==null?row.containerName():row.containerId()).exec());
                id=actual.getId();
                if(!("/"+row.containerName()).equals(actual.getName())) return false;
                calls.call(deadline,() -> requireContainer(docker,actual.getId(),new WorkspaceContainerSpec(row.taskId(),row.runId()),row.id(),networks==null?"none":networks.expectedNetwork(row.id())));
                if(row.containerId()==null) resources.created(row.id(),actual.getId());
                calls.call(deadline,() -> { docker.removeContainerCmd(actual.getId()).withForce(true).withRemoveVolumes(false).exec(); return null; });
            } catch(com.github.dockerjava.api.exception.NotFoundException absent) {
                // A timed-out create may still complete later. Absence is not proof of non-creation without a bound ID.
                if(row.containerId()==null) return false;
                id=row.containerId();
            }
            if(networks!=null && !networks.cleanup(row.id())) return false;
            resources.cleaned(row.id(),id); return true;
        } catch(RuntimeException failure) { log.warn("Registered workspace resource cleanup pending for {}",row.id()); return false; }
        finally {
            if(client!=null) try { final DockerClient closing=client; calls.call(WorkspaceDockerCalls.deadline(2),() -> { closing.close(); return null; }); }
            catch(RuntimeException failure) { log.warn("Workspace cleanup client close pending for {}",row.id()); }
        }
    }
    private static void requireVolume(DockerClient docker,WorkspaceContainerSpec spec,boolean material) {
        String name=material?spec.materialsVolume():spec.artifactsVolume();
        spec.requireVolume(docker.inspectVolumeCmd(name).exec(),material);
    }
    private static InspectContainerResponse requireContainer(DockerClient docker,String id,WorkspaceContainerSpec spec,UUID operation,String network) {
        var actual=docker.inspectContainerCmd(id).exec();
        if(!id.equals(actual.getId()) || actual.getConfig()==null) throw failure("WORKSPACE_OWNER_MISMATCH");
        spec.requireOwnership(actual.getConfig().getLabels());
        if(!operation.toString().equals(actual.getConfig().getLabels().get("io.rcagent.operation"))) throw failure("WORKSPACE_OWNER_MISMATCH");
        var host=actual.getHostConfig();
        if(host==null || !Objects.equals(network,host.getNetworkMode()) || !Boolean.TRUE.equals(host.getReadonlyRootfs())
            || Boolean.TRUE.equals(host.getPrivileged()) || !Objects.equals(host.getMemory(),WorkspaceContainerSpec.MEMORY_BYTES)
            || !Objects.equals(host.getMemorySwap(),WorkspaceContainerSpec.MEMORY_BYTES) || !Objects.equals(host.getPidsLimit(),64L)
            || !Objects.equals(host.getNanoCPUs(),500_000_000L) || Boolean.TRUE.equals(host.getPublishAllPorts())
            || !Objects.equals(host.getSecurityOpts(),spec.offlineJob().getSecurityOpts())
            || !Objects.equals(host.getTmpFs(),spec.offlineJob().getTmpFs())
            || host.getCapDrop()==null || !Set.of(host.getCapDrop()).equals(Set.of(Capability.ALL))
            || host.getCapAdd()==null || !Set.of(host.getCapAdd()).equals(Set.of(Capability.KILL,Capability.SETUID,Capability.SETGID,Capability.SETPCAP)))
            throw failure("WORKSPACE_CONTAINER_POLICY_MISMATCH");
        if(!"none".equals(network) && !Arrays.equals(host.getDns(),new String[]{"127.0.0.1"})) throw failure("WORKSPACE_DNS_POLICY_MISMATCH");
        var binds=host.getBinds();
        if(binds==null || binds.length!=2 || !new HashSet<>(Arrays.asList(binds)).equals(new HashSet<>(Arrays.asList(spec.offlineJob().getBinds()))))
            throw failure("WORKSPACE_MOUNT_POLICY_MISMATCH");
        return actual;
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code,"隔离工作区操作未完成或资源策略不匹配；不执行宿主机命令",HttpStatus.CONFLICT);
    }
}
