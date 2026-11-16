package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DockerWorkspaceSessionsTest {
    final UUID task=UUID.randomUUID(),run=UUID.randomUUID();
    final WorkspaceContainerSpec spec=new WorkspaceContainerSpec(task,run);
    final WorkspaceSessionStore store=mock(WorkspaceSessionStore.class);
    final DockerClient docker=mock(DockerClient.class,RETURNS_DEEP_STUBS);
    WorkspaceSessionMapper.Session session() { return new WorkspaceSessionMapper.Session(run,task,"READY","rcagent-holder-"+run,"anchor",spec.materialsVolume(),spec.artifactsVolume(),Instant.EPOCH,Instant.EPOCH.plusSeconds(620)); }
    @Test void readySessionWithWrongOwnerFailsClosedWithoutAllocation() {
        when(store.reserve(task,run)).thenReturn(new WorkspaceSessionStore.Reserved(session(),false,List.of()));
        when(docker.inspectContainerCmd("anchor").exec().getConfig().getLabels()).thenReturn(Map.of("io.rcagent.owner","someone-else"));
        try(var sessions=new DockerWorkspaceSessions(store,() -> docker,"image",new ObjectMapper())) {
            assertThatThrownBy(() -> sessions.ensure(task,run,() -> {})).extracting("code").isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        }
        verify(docker,never()).createVolumeCmd(); verify(docker,never()).createContainerCmd(anyString());
        verify(store).state(run,"CLEANUP_PENDING");
    }
    @Test void cleanupDoesNotDeleteForeignContainerOrProceedToVolumes() {
        when(docker.inspectContainerCmd("anchor").exec().getConfig().getLabels()).thenReturn(Map.of());
        try(var sessions=new DockerWorkspaceSessions(store,() -> docker,"image",new ObjectMapper())) {
            assertThat(sessions.cleanup(session())).isFalse();
        }
        verify(docker,never()).removeContainerCmd(anyString()); verify(docker,never()).removeVolumeCmd(anyString());
        verify(store,never()).state(run,"CLEANED");
    }
    @Test void inactiveTaskCannotEvenReserveASessionOrCreateClient() {
        try(var sessions=new DockerWorkspaceSessions(store,() -> { throw new AssertionError(); },"image",new ObjectMapper())) {
            assertThatThrownBy(() -> sessions.ensure(task,run,() -> { throw WorkspaceSessionStore.failure(); })).extracting("code").isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        }
        verifyNoInteractions(store);
    }
}
