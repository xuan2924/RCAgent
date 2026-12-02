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

@WebMvcTest(controllers={LogIngestController.class,MetricIngestController.class,SpanIngestController.class}, properties={"rcagent.ingestion.token=test-ingestion-token-at-least-32-characters", "rcagent.ingestion.previous-token=", "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN", "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, IngestionSecurity.class})
class IngestionSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean org.springframework.data.redis.core.StringRedisTemplate redis;
    @org.junit.jupiter.api.BeforeEach void allowIntake() {
        org.mockito.Mockito.when(redis.execute(org.mockito.ArgumentMatchers.<org.springframework.data.redis.core.script.RedisScript<Long>>any(),
            org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(0L);
    }
    @Test void threeSignalsDistinguishRateLimitFromCoordinationOutageAndRecover() throws Exception {
        for (String signal : new String[]{"logs", "metrics", "spans"}) {
            org.mockito.Mockito.when(redis.execute(org.mockito.ArgumentMatchers.<org.springframework.data.redis.core.script.RedisScript<Long>>any(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(2L).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("synthetic" )).thenReturn(0L);
            mvc.perform(post("/api/ingest/"+signal).header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INGESTION_RATE_LIMITED")).andExpect(header().exists("Retry-After"));
            mvc.perform(post("/api/ingest/"+signal).header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INGESTION_COORDINATION_UNAVAILABLE"));
            mvc.perform(post("/api/ingest/"+signal).header("Authorization","Bearer test-ingestion-token-at-least-32-characters")
                .contentType("application/json").content("[]")).andExpect(status().isAccepted());
        }
    }
    @Test void unauthenticatedRequestsNeverReachRedis() throws Exception {
        mvc.perform(post("/api/ingest/logs").contentType("application/json").content("[]")).andExpect(status().isUnauthorized());
        org.mockito.Mockito.verifyNoInteractions(redis);
    }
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
