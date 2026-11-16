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
    WorkspaceService service(boolean enabled) { return new WorkspaceService(new WorkspaceProperties(enabled,"unix:///var/run/docker.sock","trusted"),journal,store,sessions,executor,new ObjectMapper(),mock(WorkspaceMapper.class)); }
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
    @Test void autoCannotBypassWorkspaceConfirmation() {
        assertThat(new ToolPolicy(Map.of("workspace",ToolPolicy.Decision.AUTO),120).decision("workspace")).isEqualTo(ToolPolicy.Decision.CONFIRM);
        assertThat(ToolPolicy.defaults().decision("workspace")).isEqualTo(ToolPolicy.Decision.DENY);
    }
}
