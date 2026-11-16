package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.slf4j.*;

/** Owns run-scoped tmpfs mounts; only registered exact identities are inspected or deleted. */
public final class DockerWorkspaceSessions implements AutoCloseable {
    private static final Logger log=LoggerFactory.getLogger(DockerWorkspaceSessions.class);
    private final WorkspaceSessionStore store;
    private final Supplier<DockerClient> clients;
    private final String image;
    private final ObjectMapper json;
    private final WorkspaceDockerCalls calls=new WorkspaceDockerCalls();
    public DockerWorkspaceSessions(WorkspaceSessionStore store,Supplier<DockerClient> clients,String image,ObjectMapper json) {
        this.store=store; this.clients=clients; this.image=image; this.json=json;
    }
    public void ensure(UUID task,UUID run,Runnable active) {
        active.run();
        var reserved=store.reserve(task,run); var session=reserved.session();
        var spec=new WorkspaceContainerSpec(task,run);
        long deadline=WorkspaceDockerCalls.deadline(15);
        DockerClient client=calls.call(deadline,clients::get);
        try {
            if(!reserved.create()) {
                calls.call(deadline,() -> { checkAnchor(client,session,spec); checkVolume(client,spec,true); checkVolume(client,spec,false); return null; });
                active.run(); return;
            }
            // Never adopt a preexisting resource merely because its generated name matches.
            calls.call(deadline,() -> {
                requireAbsentVolume(client,spec.materialsVolume()); requireAbsentVolume(client,spec.artifactsVolume());
                return null;
            });
            calls.call(deadline,() -> client.createVolumeCmd().withName(spec.materialsVolume()).withDriver("local").withLabels(spec.labels()).withDriverOpts(spec.volumeOptions(true)).exec());
            calls.call(deadline,() -> client.createVolumeCmd().withName(spec.artifactsVolume()).withDriver("local").withLabels(spec.labels()).withDriverOpts(spec.volumeOptions(false)).exec());
            calls.call(deadline,() -> { checkVolume(client,spec,true); checkVolume(client,spec,false); return null; });
            var arguments=new ArrayList<String>();
            for(var material:reserved.materials()) arguments.add(json.writeValueAsString(Map.of("path",material.path(),"base64",material.contentBase64())));
            var holder=spec.offlineJob().withCapAdd(new Capability[0]).withBinds(
                new Bind(spec.materialsVolume(),new Volume("/materials"),AccessMode.rw,SELContext.none,true),new Bind(spec.artifactsVolume(),new Volume("/artifacts"),AccessMode.rw,SELContext.none,true));
            var labels=new HashMap<>(spec.labels()); labels.put("io.rcagent.role","mount-holder");
            String imageId=calls.call(deadline,() -> client.inspectImageCmd(image).exec().getId());
            active.run();
            String id=calls.call(deadline,() -> client.createContainerCmd(imageId).withName(session.anchorName()).withLabels(labels)
                .withUser("65532:65532").withHostConfig(holder).withTty(false).withAttachStdout(true).withAttachStderr(true)
                .withEntrypoint("timeout","--signal=KILL","625s","python3","-I","/opt/rcagent/seed.py").withCmd(arguments)
                .withEnv("PATH=/usr/local/bin:/usr/bin:/bin","HOME=/tmp","LANG=C.UTF-8").exec().getId());
            store.anchor(run,id);
            var output=new WorkspaceOutput(8192); var ready=new CountDownLatch(1);
            var stream=new ResultCallback.Adapter<Frame>() {
                @Override public void onNext(Frame frame) {
                    output.append(frame.getStreamType()==StreamType.STDERR,frame.getPayload());
                    if(output.snapshot().stdout().contains("RCAGENT_WORKSPACE_READY")) ready.countDown();
                }
            };
            try {
                calls.call(deadline,() -> client.attachContainerCmd(id).withStdOut(true).withStdErr(true).withFollowStream(true).exec(stream));
                active.run(); calls.call(deadline,() -> { client.startContainerCmd(id).exec(); return null; });
                boolean initialized=false;
                while(System.nanoTime()<deadline) {
                    active.run(); if(ready.await(100,TimeUnit.MILLISECONDS)) { initialized=true; break; }
                    if(output.overflowed()) break;
                }
                if(!initialized) throw WorkspaceSessionStore.failure();
                calls.call(deadline,() -> { checkVolume(client,spec,true); checkVolume(client,spec,false); return null; });
                active.run(); store.state(run,"READY");
            } finally {
                boolean interrupted=Thread.interrupted();
                try { calls.call(WorkspaceDockerCalls.deadline(2),() -> { stream.close(); return null; }); }
                finally { if(interrupted) Thread.currentThread().interrupt(); }
            }
        } catch(Exception problem) {
            store.state(run,"CLEANUP_PENDING");
            if(problem instanceof InterruptedException) Thread.currentThread().interrupt();
            throw WorkspaceSessionStore.failure();
        } finally { closeClient(client); }
    }
    public boolean cleanup(WorkspaceSessionMapper.Session session) {
        var spec=new WorkspaceContainerSpec(session.taskId(),session.runId());
        long deadline=WorkspaceDockerCalls.deadline(10);
        DockerClient client=null;
        try {
            store.state(session.runId(),"CLEANUP_PENDING");
            client=calls.call(deadline,clients::get); final DockerClient docker=client;
            calls.call(deadline,() -> {
                try {
                    var actual=docker.inspectContainerCmd(session.anchorId()==null?session.anchorName():session.anchorId()).exec();
                    spec.requireOwnership(actual.getConfig().getLabels());
                    if(!"mount-holder".equals(actual.getConfig().getLabels().get("io.rcagent.role")) || !actual.getName().equals("/"+session.anchorName())) throw WorkspaceSessionStore.failure();
                    if(session.anchorId()==null) store.anchor(session.runId(),actual.getId());
                    docker.removeContainerCmd(actual.getId()).withForce(true).withRemoveVolumes(false).exec();
                } catch(NotFoundException absent) {
                    if(session.anchorId()==null) throw WorkspaceSessionStore.failure(); // An uncertain create can still arrive late.
                }
                return null;
            });
            removeVolume(client,spec,true,deadline); removeVolume(client,spec,false,deadline);
            store.state(session.runId(),"CLEANED"); return true;
        } catch(Exception problem) {
            log.warn("Workspace session cleanup pending for {} ({})",session.runId(),problem.getClass().getSimpleName()); return false;
        } finally { if(client!=null) closeClient(client); }
    }
    private void removeVolume(DockerClient client,WorkspaceContainerSpec spec,boolean material,long deadline) {
        calls.call(deadline,() -> {
            try { checkVolume(client,spec,material); client.removeVolumeCmd(material?spec.materialsVolume():spec.artifactsVolume()).exec(); }
            catch(NotFoundException absent) { /* Exact registered volume already absent. */ }
            return null;
        });
    }
    private static void requireAbsentVolume(DockerClient client,String name) {
        try { client.inspectVolumeCmd(name).exec(); }
        catch(NotFoundException absent) { return; }
        throw WorkspaceSessionStore.failure();
    }
    private static void checkVolume(DockerClient client,WorkspaceContainerSpec spec,boolean material) {
        spec.requireVolume(client.inspectVolumeCmd(material?spec.materialsVolume():spec.artifactsVolume()).exec(),material);
    }
    private static void checkAnchor(DockerClient client,WorkspaceSessionMapper.Session session,WorkspaceContainerSpec spec) {
        if(session.anchorId()==null) throw WorkspaceSessionStore.failure();
        var anchor=client.inspectContainerCmd(session.anchorId()).exec(); spec.requireOwnership(anchor.getConfig().getLabels());
        if(!"mount-holder".equals(anchor.getConfig().getLabels().get("io.rcagent.role")) || !Boolean.TRUE.equals(anchor.getState().getRunning())) throw WorkspaceSessionStore.failure();
    }
    private void closeClient(DockerClient client) {
        boolean interrupted=Thread.interrupted();
        try { calls.call(WorkspaceDockerCalls.deadline(2),() -> { client.close(); return null; }); }
        catch(RuntimeException failure) { log.warn("Workspace session client close pending"); }
        finally { if(interrupted) Thread.currentThread().interrupt(); }
    }
    public void close() { calls.close(); }
}
