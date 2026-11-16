package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.agent.*;
import io.rcagent.task.TaskView;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceServiceTest {
    final UUID task=UUID.randomUUID(),run=UUID.randomUUID();
    final MyBatisWorkspaceJournal journal=mock(MyBatisWorkspaceJournal.class);
    final DockerWorkspaceSessions sessions=mock(DockerWorkspaceSessions.class);
    final DockerWorkspaceExecutor executor=mock(DockerWorkspaceExecutor.class);
    final WorkspaceSessionStore store=mock(WorkspaceSessionStore.class);
    WorkspaceService service(boolean enabled) { return new WorkspaceService(new WorkspaceProperties(enabled,"unix:///var/run/docker.sock","trusted"),journal,store,sessions,executor,new ObjectMapper(),mock(WorkspaceMapper.class),mock(DockerWorkspaceNetwork.class)); }
    final TaskView scope=new TaskView(task,"symptom","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(60),"RUNNING","admin",Instant.EPOCH,null);
    @Test void disabledDoesNotTouchDockerOrPersistentSideEffectState() {
        var tool=service(false).wrap(task,run,(task,call,active) -> { throw new AssertionError(); });
        assertThatThrownBy(() -> tool.execute(scope,new DiagnosticModel.Call("call","workspace","{}"),() -> {})).extracting("code").isEqualTo("WORKSPACE_DISABLED");
        verifyNoInteractions(journal,sessions,executor);
    }
    @Test void recordsUnsafeIntentBeforeAllocatingAndReturnsNonObservationEvidence() {
        when(executor.execute(eq(task),eq(run),any(),any(),any())).thenReturn(new WorkspaceExecutor.Result(0,"test","",false,"EXITED",true));
        var tools=service(true).wrap(task,run,(task,call,active) -> { throw new AssertionError(); });
        var result=tools.execute(scope,new DiagnosticModel.Call("call","workspace","{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"echo test\"}"),() -> {});
        var order=inOrder(journal,sessions,executor);
        order.verify(journal).prepare(eq(task),eq(run),any(),any());
        order.verify(sessions).ensure(eq(task),eq(run),any());
        order.verify(executor).execute(eq(task),eq(run),any(),any(),any());
        order.verify(journal).finish(eq(task),eq(run),any(),any());
        assertThat(result.source()).isEqualTo("WORKSPACE"); assertThat(result.hasObservations()).isFalse();
    }
    @Test void failingOldestCleanupDoesNotStarveLaterExpiredSessions() {
        UUID later=UUID.randomUUID();
        var first=new WorkspaceSessionMapper.Session(run,task,"READY","holder-1","id1","m1","a1",Instant.EPOCH,Instant.EPOCH);
        var second=new WorkspaceSessionMapper.Session(later,task,"READY","holder-2","id2","m2","a2",Instant.EPOCH,Instant.EPOCH);
        var rotation=new java.util.ArrayDeque<>(List.of(first,second));
        when(store.expired()).thenAnswer(call -> List.copyOf(rotation));
        when(store.find(task,run)).thenReturn(Optional.of(first)); when(store.find(task,later)).thenReturn(Optional.of(second));
        doAnswer(call -> { UUID attempted=call.getArgument(0); var row=rotation.stream().filter(value -> value.runId().equals(attempted)).findFirst().orElseThrow(); rotation.remove(row); rotation.addLast(row); return null; })
            .when(store).state(any(),eq("CLEANUP_PENDING"));
        when(sessions.cleanup(first)).thenReturn(false); when(sessions.cleanup(second)).thenReturn(true);
        var service=service(true); service.cleanupExpired(); service.cleanupExpired();
        verify(sessions).cleanup(first); verify(sessions).cleanup(second);
    }
    @Test void dnsPreparationFailureSkipsUnattemptedJobAndAllowsSessionCleanupWithoutClearingUncertainty() {
        var mapper=mock(WorkspaceMapper.class); var networks=mock(DockerWorkspaceNetwork.class);
        var operation=new java.util.concurrent.atomic.AtomicReference<UUID>();
        var cleaned=new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call -> { operation.set(call.getArgument(2)); return null; }).when(journal).reserve(eq(task),eq(run),any(),anyString());
        when(journal.cleanUnstarted(any())).thenAnswer(call -> { cleaned.set(true); return true; });
        when(networks.open(eq(task),eq(run),any(),anyString(),any())).thenThrow(new io.rcagent.common.BusinessException("WORKSPACE_NETWORK_DENIED","DNS rejected",org.springframework.http.HttpStatus.FORBIDDEN));
        when(networks.cleanup(any())).thenReturn(true);
        when(mapper.pendingCleanup(task,run)).thenAnswer(call -> cleaned.get()?Optional.empty():Optional.of(new WorkspaceMapper.Row(operation.get(),task,run,"SHELL","artifacts","{}","UNCERTAIN","rcagent-job-"+operation.get(),null,"PENDING",null,Instant.EPOCH,null)));
        var session=new WorkspaceSessionMapper.Session(run,task,"READY","holder","holder-id","materials","artifacts",Instant.EPOCH,Instant.EPOCH);
        when(store.find(task,run)).thenReturn(Optional.of(session));
        try(var realExecutor=new DockerWorkspaceExecutor(() -> { throw new AssertionError("job client must not be opened"); },journal,"image",new ObjectMapper(),networks)) {
            var service=new WorkspaceService(new WorkspaceProperties(true,"unix:///var/run/docker.sock","image",Set.of("docs.example.org:443"),"proxy"),journal,store,sessions,realExecutor,new ObjectMapper(),mapper,networks);
            var tools=service.wrap(task,run,(task,call,active) -> { throw new AssertionError(); });
            assertThatThrownBy(() -> tools.execute(scope,new DiagnosticModel.Call("call","workspace","{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"printf ok\",\"networkTarget\":\"docs.example.org:443\"}"),() -> {})).extracting("code").isEqualTo("WORKSPACE_RESULT_UNCERTAIN");
            service.cleanup(task,run);
        }
        verify(journal,never()).beginCreate(any()); verify(sessions).cleanup(session);
        verify(journal).finish(eq(task),eq(run),any(),argThat(result -> !result.cleaned()));
    }
    @Test void oneCleanedOperationCannotReleaseVolumesWhileAnotherRemainsPending() {
        var mapper=mock(WorkspaceMapper.class); var networks=mock(DockerWorkspaceNetwork.class);
        var session=new WorkspaceSessionMapper.Session(run,task,"CLEANUP_PENDING","holder","holder-id","materials","artifacts",Instant.EPOCH,Instant.EPOCH);
        when(store.find(task,run)).thenReturn(Optional.of(session));
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();
        var firstRow=new WorkspaceMapper.Row(first,task,run,"SHELL","artifacts","{}","UNCERTAIN","rcagent-job-"+first,"first-id","PENDING",null,Instant.EPOCH,null);
        var secondRow=new WorkspaceMapper.Row(second,task,run,"SHELL","artifacts","{}","UNCERTAIN","rcagent-job-"+second,null,"PENDING",null,Instant.EPOCH,null);
        when(mapper.pendingCleanup(task,run)).thenReturn(Optional.of(firstRow),Optional.of(secondRow));
        when(executor.cleanupRegistered(firstRow)).thenReturn(true);
        var service=new WorkspaceService(new WorkspaceProperties(true,"unix:///var/run/docker.sock","trusted"),journal,store,sessions,executor,new ObjectMapper(),mapper,networks);
        service.cleanup(task,run);
        verify(mapper).cleanup(first,"first-id","PENDING"); verify(sessions,never()).cleanup(any());
    }
    @Test void syntacticallyValidButUnlistedNetworkTargetIsRejectedBeforeAnyIntentOrResource() {
        var tools=service(true).wrap(task,run,(task,call,active) -> { throw new AssertionError(); });
        assertThatThrownBy(() -> tools.execute(scope,new DiagnosticModel.Call("call","workspace","{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"printf ok\",\"networkTarget\":\"docs.example.org:443\"}"),() -> {}))
            .extracting("code").isEqualTo("WORKSPACE_NETWORK_DENIED");
        verifyNoInteractions(journal,sessions,executor);
    }
    @Test void autoCannotBypassWorkspaceConfirmation() {
        assertThat(new ToolPolicy(Map.of("workspace",ToolPolicy.Decision.AUTO),120).decision("workspace")).isEqualTo(ToolPolicy.Decision.CONFIRM);
        assertThat(ToolPolicy.defaults().decision("workspace")).isEqualTo(ToolPolicy.Decision.DENY);
    }
}
