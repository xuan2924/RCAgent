package io.rcagent.task;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = RuntimeConfigController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class})
class RuntimeConfigControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean RuntimeConfigStore configs;

    @Test
    void administratorReadsAndPublishesThePinnedTruth() throws Exception {
        when(configs.current())
                .thenReturn(new RuntimeConfigVersion(1, new RuntimeParameters(60, 600, 3)));
        when(configs.publish(new RuntimeParameters(90, 300, 5), "admin"))
                .thenReturn(new RuntimeConfigVersion(2, new RuntimeParameters(90, 300, 5)));

        mvc.perform(get("/api/admin/runtime-config").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.parameters.timeoutSeconds").value(600));

        mvc.perform(post("/api/admin/runtime-config").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaseSeconds\":90,\"timeoutSeconds\":300,\"maxAttempts\":5}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.parameters.maxAttempts").value(5));

        verify(configs).publish(new RuntimeParameters(90, 300, 5), "admin");
    }

    @Test
    void operatorCannotReadOrPublish() throws Exception {
        mvc.perform(get("/api/admin/runtime-config").with(user("operator").roles("OPERATOR")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/runtime-config").with(user("operator").roles("OPERATOR")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaseSeconds\":90,\"timeoutSeconds\":300,\"maxAttempts\":5}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(configs);
    }

    @Test
    void invalidParametersAreRejectedBeforePublishing() throws Exception {
        mvc.perform(post("/api/admin/runtime-config").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leaseSeconds\":90,\"timeoutSeconds\":59,\"maxAttempts\":5}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(configs);
    }
}
