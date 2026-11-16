package io.rcagent.workspace;

import io.rcagent.agent.AgentMapper;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.task.TaskService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers=WorkspaceController.class,properties={"rcagent.auth.username=admin","rcagent.auth.password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class WorkspaceControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean WorkspaceProperties settings;
    @MockitoBean WorkspaceMaterials materials;
    @MockitoBean WorkspaceMapper operations;
    @MockitoBean WorkspaceNetworkMapper networks;
    @MockitoBean WorkspaceSessionMapper sessions;
    @MockitoBean WorkspaceService workspace;
    @MockitoBean TaskService tasks;
    @MockitoBean AgentMapper audit;
    @Test void networkResponseProjectsPublicContractWithoutPersistenceFields() throws Exception {
        UUID task=UUID.randomUUID(),run=UUID.randomUUID(),operation=UUID.randomUUID();
        when(networks.list(task)).thenReturn(java.util.List.of(new WorkspaceNetworkMapper.Row(operation,task,run,"docs.example.org:443","8.8.8.8","net","network-id",true,"proxy",null,true,"CLEANUP_PENDING",java.time.Instant.EPOCH)));
        mvc.perform(get("/api/tasks/"+task+"/workspace").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.networks[0].target").value("docs.example.org:443"))
            .andExpect(jsonPath("$.networks[0].operationId").value(operation.toString()))
            .andExpect(jsonPath("$.networks[0].state").value("CLEANUP_PENDING"))
            .andExpect(jsonPath("$.networks[0].taskId").doesNotExist())
            .andExpect(jsonPath("$.networks[0].networkStarted").doesNotExist())
            .andExpect(jsonPath("$.networks[0].proxyStarted").doesNotExist())
            .andExpect(jsonPath("$.networks[0].createdAt").doesNotExist());
    }
    @Test void importRequiresCsrfConfirmationAndUsesAuthenticatedActor() throws Exception {
        UUID task=UUID.randomUUID(); String path="/api/tasks/"+task+"/workspace/materials";
        String input="{\"path\":\"materials/notes.txt\",\"content\":\"data\",\"confirmed\":true,\"actor\":\"spoofed\"}";
        mvc.perform(post(path).contentType("application/json").content(input)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("real-admin").roles("ADMIN")).contentType("application/json").content(input)).andExpect(status().isForbidden());
        verifyNoInteractions(materials);
        mvc.perform(post(path).with(user("real-admin").roles("ADMIN")).with(csrf()).contentType("application/json").content(input)).andExpect(status().isOk());
        verify(materials).importText(task,"materials/notes.txt","data","real-admin");
    }
}
