package io.rcagent.workspace;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.rcagent.agent.AgentMapper;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.task.TaskService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.*;

@WebMvcTest(
        controllers = WorkspaceController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class WorkspaceControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean WorkspaceService workspace;
    @MockitoBean TaskService tasks;
    @MockitoBean AgentMapper audit;

    @Test
    void disabledStatusKeepsHistoricalMaterialsAndExplicitCapabilitySummary() throws Exception {
        UUID task = UUID.randomUUID();
        when(workspace.materials(task))
                .thenReturn(
                        List.of(
                                new WorkspaceStore.MaterialView(
                                        "materials/log", 4, "admin", Instant.EPOCH)));
        when(workspace.capabilities(true, false))
                .thenReturn(
                        new WorkspaceService.Capabilities(
                                false, false, "WORKSPACE_DISABLED", true, false));
        mvc.perform(get("/api/tasks/" + task + "/workspace").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.disabledReason").value("WORKSPACE_DISABLED"))
                .andExpect(jsonPath("$.hasMaterials").value(true))
                .andExpect(jsonPath("$.hasOperations").value(false))
                .andExpect(jsonPath("$.materials[0].path").value("materials/log"))
                .andExpect(jsonPath("$.networks").doesNotExist())
                .andExpect(jsonPath("$.networkTargets").doesNotExist());
    }

    @Test
    void enabledEmptyWorkspaceIsAvailableAndHasNoMaterialsOrOperations() throws Exception {
        UUID task = UUID.randomUUID();
        when(workspace.capabilities(false, false))
                .thenReturn(new WorkspaceService.Capabilities(true, true, null, false, false));
        mvc.perform(get("/api/tasks/" + task + "/workspace").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.disabledReason").isEmpty())
                .andExpect(jsonPath("$.hasMaterials").value(false))
                .andExpect(jsonPath("$.hasOperations").value(false));
    }

    @Test
    void confirmedCleanupReturnsNoContent() throws Exception {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(tasks.get(task)).thenReturn(new io.rcagent.task.TaskView(task,"","orders",Instant.EPOCH,Instant.EPOCH,
                "COMPLETED","admin",Instant.EPOCH,null));
        when(workspace.hasSession(task,run)).thenReturn(true);
        mvc.perform(post("/api/tasks/" + task + "/workspace/sessions/" + run + "/cleanup")
                .with(user("admin").roles("ADMIN")).with(csrf()).contentType("application/json").content("{\"confirmed\":true}"))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(workspace).cleanup(task, run);
    }

    @Test
    void importRequiresCsrfConfirmationAndUsesAuthenticatedActor() throws Exception {
        UUID task = UUID.randomUUID();
        String path = "/api/tasks/" + task + "/workspace/materials";
        String input =
                "{\"path\":\"materials/notes.txt\",\"content\":\"data\",\"confirmed\":true,\"actor\":\"spoofed\"}";
        mvc.perform(post(path).contentType("application/json").content(input))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user("real-admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content(input))
                .andExpect(status().isForbidden());
        verifyNoInteractions(workspace);
        mvc.perform(
                        post(path)
                                .with(user("real-admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(input))
                .andExpect(status().isNoContent());
        verify(workspace).importText(task, "materials/notes.txt", "data", "real-admin");
    }
}
