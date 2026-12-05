package io.rcagent.agent;

import io.rcagent.agent.tools.ToolPolicy;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.rcagent.auth.SecurityConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

@WebMvcTest(
        controllers = ToolPolicyController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class ToolPolicyControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ToolPolicyService policy;

    @Test
    void policyWritesRequireAuthenticationAndCsrf() throws Exception {
        mvc.perform(get("/api/configuration/tool-policy")).andExpect(status().isUnauthorized());
        mvc.perform(
                        put("/api/configuration/tool-policy")
                                .with(user("admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content("{\"tools\":{\"query_logs\":\"DENY\"}}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(policy);
    }

    @Test
    void readsAndWritesTheAutomaticOrDenyPolicyOnly() throws Exception {
        var settings = new ToolPolicy(Map.of("query_logs", ToolPolicy.Decision.DENY));
        when(policy.settings()).thenReturn(settings);
        when(policy.update(settings)).thenReturn(settings);
        mvc.perform(get("/api/configuration/tool-policy").with(user("reader").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tools.query_logs").value("DENY"));
        mvc.perform(
                        put("/api/configuration/tool-policy")
                                .with(user("admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content("{\"tools\":{\"query_logs\":\"DENY\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tools.query_logs").value("DENY"));
        mvc.perform(
                        put("/api/configuration/tool-policy")
                                .with(user("admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"tools\":{\"host_shell\":\"AUTO\"}}"))
                .andExpect(status().isBadRequest());
        verify(policy).update(settings);
    }
}
