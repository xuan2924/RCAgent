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

import java.util.UUID;

@WebMvcTest(
        controllers = ApprovalController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class ApprovalControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ApprovalStore store;
    @MockitoBean ToolPolicyService policy;
    @MockitoBean TaskService tasks;

    @Test
    void authenticationCsrfAndTrustedAdministratorAreMandatory() throws Exception {
        UUID task = UUID.randomUUID(), approval = UUID.randomUUID();
        String path = "/api/tasks/" + task + "/approvals/" + approval + "/decision";
        String body =
                "{\"fingerprint\":\""
                        + "a".repeat(64)
                        + "\",\"approve\":true,\"administrator\":\"spoofed\"}";
        mvc.perform(get("/api/tasks/" + task + "/approvals")).andExpect(status().isUnauthorized());
        mvc.perform(
                        post(path)
                                .with(user("actual-admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(store);
        mvc.perform(
                        post(path)
                                .with(user("actual-admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isOk());
        verify(store).decide(task, approval, "a".repeat(64), true, "actual-admin");
    }

    @Test
    void invalidFingerprintAndUnimplementedPolicyAreRejected() throws Exception {
        mvc.perform(
                        post("/api/tasks/"
                                        + UUID.randomUUID()
                                        + "/approvals/"
                                        + UUID.randomUUID()
                                        + "/decision")
                                .with(user("admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content("{\"fingerprint\":\"wrong\",\"approve\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        put("/api/configuration/tool-policy")
                                .with(user("admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(
                                        "{\"tools\":{\"host_shell\":\"AUTO\"},\"approvalSeconds\":120}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(store, policy);
    }
}
