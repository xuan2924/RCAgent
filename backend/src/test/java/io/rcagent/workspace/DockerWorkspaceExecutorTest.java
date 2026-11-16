package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.*;
import com.github.dockerjava.api.model.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DockerWorkspaceExecutorTest {
    final UUID task=UUID.randomUUID(),run=UUID.randomUUID(),operation=UUID.randomUUID();
    final WorkspaceContainerSpec spec=new WorkspaceContainerSpec(task,run);
    final DockerClient docker=mock(DockerClient.class,RETURNS_DEEP_STUBS);
    final WorkspaceResourceJournal journal=mock(WorkspaceResourceJournal.class);
    final WorkspaceOperation request=new WorkspaceOperation(WorkspaceOperation.Kind.SHELL,new WorkspacePath("artifacts"),"printf test",1);
    DockerWorkspaceExecutor executor() { return new DockerWorkspaceExecutor(() -> docker,journal,"trusted-image",new ObjectMapper()); }
    void volume(boolean material) {
        var response=mock(InspectVolumeResponse.class);
        String name=material?spec.materialsVolume():spec.artifactsVolume();
        when(response.getName()).thenReturn(name); when(response.getDriver()).thenReturn("local");
        when(response.getLabels()).thenReturn(spec.labels()); when(response.getOptions()).thenReturn(spec.volumeOptions(material));
        when(docker.inspectVolumeCmd(name).exec()).thenReturn(response);
    }
    boolean completeStream=true;
    @SuppressWarnings("unchecked")
    void job(byte[] output) {
        volume(true); volume(false);
        when(docker.inspectImageCmd("trusted-image").exec().getId()).thenReturn("sha256:trusted");
        var create=mock(CreateContainerCmd.class,RETURNS_SELF);
        when(docker.createContainerCmd("sha256:trusted")).thenReturn(create);
        var created=mock(CreateContainerResponse.class); when(created.getId()).thenReturn("job-id"); when(create.exec()).thenReturn(created);
        var inspection=mock(InspectContainerResponse.class,RETURNS_DEEP_STUBS);
        when(inspection.getId()).thenReturn("job-id");
        var labels=new HashMap<>(spec.labels()); labels.put("io.rcagent.operation",operation.toString());
        var host=new java.util.concurrent.atomic.AtomicReference<HostConfig>();
        when(create.withHostConfig(any())).thenAnswer(call -> { host.set(call.getArgument(0)); return create; });
        when(inspection.getConfig().getLabels()).thenReturn(labels); when(inspection.getHostConfig()).thenAnswer(call -> host.get());
        when(inspection.getState().getRunning()).thenReturn(false); when(inspection.getState().getExitCodeLong()).thenReturn(0L);
        when(docker.inspectContainerCmd("job-id").exec()).thenReturn(inspection);
        var attach=mock(AttachContainerCmd.class,RETURNS_SELF); when(docker.attachContainerCmd("job-id")).thenReturn(attach);
        doAnswer(invocation -> {
            ResultCallback<Frame> callback=invocation.getArgument(0);
            callback.onNext(new Frame(StreamType.STDOUT,output)); if(completeStream) callback.onComplete(); return callback;
        }).when(attach).exec(any(ResultCallback.class));
    }
    @Test void boundedOutputIsRedactedAndContainerRemovedOnlyAfterOwnershipCheck() throws Exception {
        job("Authorization: Bearer super-secret-value".getBytes(StandardCharsets.UTF_8));
        var result=executor().execute(task,run,operation,request,() -> {});
        assertThat(result.exitCode()).isZero(); assertThat(result.cleaned()).isTrue();
        assertThat(result.stdout()).doesNotContain("super-secret-value");
        var order=inOrder(journal,docker);
        order.verify(journal).reserve(task,run,operation,"rcagent-job-"+operation);
        order.verify(docker).inspectVolumeCmd(spec.materialsVolume());
        verify(journal).created(operation,"job-id"); verify(journal).cleaned(operation,"job-id");
        verify(docker.removeContainerCmd("job-id").withForce(true).withRemoveVolumes(false)).exec();
        verify(docker).close();
    }
    @Test void networkJobRequiresPinnedProxyAndBothCleanupPlanesBeforePublishingClean() {
        job("ok".getBytes(StandardCharsets.UTF_8));
        var networks=mock(DockerWorkspaceNetwork.class);
        when(networks.open(eq(task),eq(run),eq(operation),eq("docs.example.org:443"),any())).thenReturn(new DockerWorkspaceNetwork.Lease("network-id","http://172.30.0.2:3128"));
        when(networks.cleanup(operation)).thenReturn(false);
        try(var executor=new DockerWorkspaceExecutor(() -> docker,journal,"trusted-image",new ObjectMapper(),networks)) {
            var connected=new WorkspaceOperation(WorkspaceOperation.Kind.SHELL,new WorkspacePath("artifacts"),"printf ok",1,"docs.example.org:443");
            var result=executor.execute(task,run,operation,connected,() -> {});
            assertThat(result.termination()).isEqualTo("EXITED"); assertThat(result.cleaned()).isFalse();
        }
        verify(docker.createContainerCmd("sha256:trusted")).withHostConfig(argThat(host -> "network-id".equals(host.getNetworkMode()) && Arrays.equals(host.getDns(),new String[]{"127.0.0.1"})));
        verify(docker.createContainerCmd("sha256:trusted")).withEnv(argThat((List<String> env) -> env.contains("HTTPS_PROXY=http://172.30.0.2:3128")));
        verify(journal).cleanupPending(operation,"job-id"); verify(journal,never()).cleaned(any(),any());
    }
    @Test void submittedButUnknownJobStillCannotBeCleanedByTemporaryAbsence() {
        var row=new WorkspaceMapper.Row(operation,task,run,"SHELL","artifacts","{}","UNCERTAIN","rcagent-job-"+operation,null,"PENDING",null,java.time.Instant.EPOCH,null);
        when(journal.creationStarted(operation)).thenReturn(true);
        when(docker.inspectContainerCmd(row.containerName()).exec()).thenThrow(new com.github.dockerjava.api.exception.NotFoundException("not yet visible"));
        try(var executor=executor()) { assertThat(executor.cleanupRegistered(row)).isFalse(); }
        verify(journal,never()).cleaned(any(),any());
    }
    @Test void overflowKillsTheJobAndNeverPublishesUnlimitedOutput() {
        job(new byte[9000]);
        var result=executor().execute(task,run,operation,request,() -> {});
        assertThat(result.truncated()).isTrue(); assertThat(result.termination()).isEqualTo("OUTPUT_LIMIT"); assertThat(result.cleaned()).isTrue();
    }
    @Test void incompleteDrainIsVisibleAndCannotBeSavedAsCompleted() {
        completeStream=false; job("partial".getBytes(StandardCharsets.UTF_8));
        try(var executor=executor()) {
            var result=executor.execute(task,run,operation,request,() -> {});
            assertThat(result.termination()).isEqualTo("OUTPUT_INCOMPLETE"); assertThat(result.truncated()).isTrue(); assertThat(result.cleaned()).isTrue();
        }
    }
    @Test void blockedStartReturnsUncertainWithinCommandAndCleanupBudgets() {
        job(new byte[0]);
        var start=docker.startContainerCmd("job-id");
        doAnswer(invocation -> { new java.util.concurrent.CountDownLatch(1).await(); return null; }).when(start).exec();
        long began=System.nanoTime();
        try(var executor=executor()) {
            var result=executor.execute(task,run,operation,request,() -> {});
            assertThat(result.termination()).isEqualTo("WORKSPACE_CONTROL_TIMEOUT");
            assertThat(java.time.Duration.ofNanos(System.nanoTime()-began)).isLessThan(java.time.Duration.ofSeconds(5));
            assertThat(result.truncated()).isTrue();
        }
    }
    @Test void volumeMismatchFailsClosedBeforeContainerCreation() {
        volume(true);
        when(docker.inspectVolumeCmd(spec.materialsVolume()).exec().getOptions()).thenReturn(Map.of());
        var result=executor().execute(task,run,operation,request,() -> {});
        assertThat(result.termination()).isEqualTo("WORKSPACE_VOLUME_POLICY_MISMATCH");
        verify(docker,never()).createContainerCmd(anyString()); verify(journal).cleanupPending(operation,null);
    }
}
