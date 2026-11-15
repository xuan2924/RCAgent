package io.rcagent.telemetry;

import io.rcagent.auth.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers={LogIngestController.class,MetricIngestController.class,SpanIngestController.class}, properties={"rcagent.ingestion.token=test-ingestion-token-at-least-32-characters", "rcagent.ingestion.previous-token=", "rcagent.auth.username=admin", "rcagent.auth.password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, IngestionSecurity.class})
class IngestionSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean LogIngestion ingestion;
    @MockitoBean MetricIngestion metrics;
    @MockitoBean SpanIngestion spans;
    @Test void spansRequireIngestionCredentialsRatherThanAnAdministratorSession() throws Exception {
        mvc.perform(post("/api/ingest/spans").with(user("admin").roles("ADMIN")).contentType("application/json").content("[]"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ingest/spans").header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isAccepted());
    }
    @Test void metricsUseTheSameIndependentCredentialBoundary() throws Exception {
        mvc.perform(post("/api/ingest/metrics").with(user("admin").roles("ADMIN")).contentType("application/json").content("[]"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ingest/metrics").header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isAccepted());
    }
    @Test void adminSessionCannotReplaceIngestionCredential() throws Exception {
        mvc.perform(post("/api/ingest/logs").with(user("admin").roles("ADMIN")).contentType("application/json").content("[]"))
                .andExpect(status().isUnauthorized());
    }
    @Test void ingestionTokenDoesNotGrantAdministratorAccess() throws Exception {
        mvc.perform(get("/api/tasks").header("Authorization","Bearer test-ingestion-token-at-least-32-characters"))
                .andExpect(status().isUnauthorized());
    }
    @Test void validTokenDoesNotNeedSessionCsrf() throws Exception {
        mvc.perform(post("/api/ingest/logs").header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isAccepted());
    }
    @Test void oversizedBodyIsRejectedBeforeDeserialization() throws Exception {
        mvc.perform(post("/api/ingest/logs").header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("x".repeat(524289))).andExpect(status().isPayloadTooLarge());
    }
}
