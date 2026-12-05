package io.rcagent.auth;

import io.rcagent.task.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers={TaskController.class, SessionController.class, io.rcagent.telemetry.ingest.KafkaTelemetryHealthController.class}, properties={
    "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN", "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class SecurityBoundaryTest {
    @Autowired MockMvc mvc;
    @MockitoBean TaskService tasks;
    @MockitoBean io.rcagent.telemetry.ingest.KafkaTelemetryHealth health;
    @Test void kafkaHealthRequiresAdmin() throws Exception {
        mvc.perform(get("/api/telemetry/kafka-health")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/telemetry/kafka-health").with(user("reader").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/telemetry/kafka-health").with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
    }
    @Test void anonymousCannotReadTasks() throws Exception {
        mvc.perform(get("/api/tasks")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
    @Test void authenticatedWritesRequireCsrf() throws Exception {
        mvc.perform(post("/api/tasks").with(user("admin").roles("ADMIN")).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
    @Test void csrfBootstrapIsPublicAndSessionIdentityIsProtected() throws Exception {
        mvc.perform(get("/api/session/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        mvc.perform(get("/api/session").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("admin"));
    }
    @Test void invalidWindowPayloadIsRejected() throws Exception {
        mvc.perform(post("/api/tasks").with(user("admin").roles("ADMIN")).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
    }
}
