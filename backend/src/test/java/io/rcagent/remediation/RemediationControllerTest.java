package io.rcagent.remediation;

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

import java.util.UUID;

@WebMvcTest(
        controllers = RemediationController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class RemediationControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean RemediationService service;

    @Test
    void onlyAuthenticatedCsrfConfirmationReachesThePredefinedAction() throws Exception {
        UUID task = UUID.randomUUID(),
                id = UUID.randomUUID(),
                run = UUID.randomUUID(),
                epoch = UUID.randomUUID();
        String path = "/api/tasks/" + task + "/remediations/restore-mock";
        String body =
                "{\"requestId\":\""
                        + id
                        + "\",\"runId\":\""
                        + run
                        + "\",\"sourceEpoch\":\""
                        + epoch
                        + "\",\"expectedRevision\":3,\"confirmed\":true,\"actor\":\"spoofed\",\"command\":\"not-executed\"}";
        mvc.perform(post(path).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user("admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(
                        post(path)
                                .with(user("real-admin").roles("ADMIN"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isOk());
        verify(service)
                .confirm(
                        task,
                        new RemediationService.Confirmation(id, run, epoch, 3, true),
                        "real-admin");
    }
}
