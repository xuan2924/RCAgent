package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.task.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class WorkspaceMaterialsTest {
    final UUID task = UUID.randomUUID();
    final WorkspaceSessionMapper mapper = mock(WorkspaceSessionMapper.class);
    final TaskMapper tasks = mock(TaskMapper.class);
    final WorkspaceStore materials =
            new WorkspaceStore(
                    mock(WorkspaceMapper.class),
                    mapper,
                    mock(io.rcagent.agent.AgentMapper.class),
                    tasks,
                    new SchedulingProperties(60, 600, 3, "tasks"),
                    new com.fasterxml.jackson.databind.ObjectMapper(), event -> {});

    void taskExists() {
        when(tasks.lockMany(Set.of(task)))
                .thenReturn(
                        List.of(
                                new TaskView(
                                        task,
                                        "symptom",
                                        "orders",
                                        Instant.EPOCH,
                                        Instant.EPOCH.plusSeconds(60),
                                        "RUNNING",
                                        "admin",
                                        Instant.EPOCH,
                                        null)));
    }

    @Test
    void importsTextOnlyBeforeSessionAllocationAndKeepsRealActor() {
        taskExists();
        when(mapper.materials(task)).thenReturn(List.of());
        materials.importText(task, "materials/config.txt", "safe data", "actual-admin");
        verify(mapper)
                .addMaterial(
                        task,
                        "materials/config.txt",
                        Base64.getEncoder()
                                .encodeToString(
                                        "safe data"
                                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        9,
                        "actual-admin");
        when(mapper.hasSession(task)).thenReturn(true);
        assertThatThrownBy(
                        () ->
                                materials.importText(
                                        task, "materials/other.txt", "other", "actual-admin"))
                .extracting("code")
                .isEqualTo("WORKSPACE_MATERIALS_FROZEN");
    }

    @Test
    void totalByteBudgetAndWrongRootAreRejectedWithoutWrites() {
        taskExists();
        when(mapper.materials(task))
                .thenReturn(
                        List.of(
                                new WorkspaceSessionMapper.Material(
                                        "materials/a", "", 262144, "admin", Instant.EPOCH)));
        assertThatThrownBy(() -> materials.importText(task, "materials/new", "x", "admin"))
                .extracting("code")
                .isEqualTo("WORKSPACE_MATERIAL_LIMIT");
        assertThatThrownBy(() -> materials.importText(task, "artifacts/new", "x", "admin"))
                .extracting("code")
                .isEqualTo("WORKSPACE_MATERIAL_INVALID");
        verify(mapper, never()).addMaterial(any(), anyString(), anyString(), anyInt(), anyString());
    }
}
