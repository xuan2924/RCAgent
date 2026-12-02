package io.rcagent.agent;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.task.TaskService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.*;

@WebMvcTest(
        controllers = AgentController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class AgentControllerTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean InvocationLedger ledger;
    @Autowired MockMvc mvc;
    @MockitoBean AgentConfigurationService configuration;
    @MockitoBean TaskService tasks;
    @MockitoBean AgentMapper mapper;
    @MockitoBean AgentEventStreams streams;
    @MockitoBean ChildExecutions children;

    @Test
    void requiresLoginAndCsrfForConfigurationChanges() throws Exception {
        mvc.perform(get("/api/configuration/agent")).andExpect(status().isUnauthorized());
        mvc.perform(
                        put("/api/configuration/agent")
                                .with(user("admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(configuration);
    }

    @Test
    void exposesOnlySecretConfiguredFlagAndValidatesLimits() throws Exception {
        when(configuration.view())
                .thenReturn(new AgentConfigurationService.View(AgentSettings.defaults(), true));
        mvc.perform(get("/api/configuration/agent").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyConfigured").value(true))
                .andExpect(jsonPath("$.apiKey").doesNotExist());
        mvc.perform(
                        put("/api/configuration/agent")
                                .with(user("admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"model\":\"deepseek-chat\",\"prompt\":\"test\",\"limits\":{\"rounds\":999,\"toolCalls\":1,\"contextCharacters\":1000,\"responseCharacters\":1000}}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unpublishedReportIsNotACompletedDiagnosisAndBadCursorIsRejected() throws Exception {
        UUID id = UUID.randomUUID();
        when(mapper.finalReport(id)).thenReturn(Optional.empty());
        mvc.perform(get("/api/tasks/" + id + "/report").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NOT_PUBLISHED"))
                .andExpect(jsonPath("$.report").isEmpty());
        mvc.perform(
                        get("/api/tasks/" + id + "/stream")
                                .header("Last-Event-ID", "-1")
                                .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(streams);
    }
}
