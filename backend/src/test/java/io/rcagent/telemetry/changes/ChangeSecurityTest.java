package io.rcagent.telemetry.changes;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.alert.AlertSecurity;
import io.rcagent.auth.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** The change webhook accepts the telemetry bearer credential, never an admin session. */
@WebMvcTest(controllers = ChangeSecurityTest.Probe.class, properties = {
        "rcagent.alerts.token=test-alert-webhook-token-at-least-thirty-two-characters",
        "rcagent.alerts.previous-token=",
        "rcagent.ingestion.token=test-ingestion-token-at-least-thirty-two-characters",
        "rcagent.ingestion.previous-token=",
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, AlertSecurity.class, ChangeSecurity.class, ChangeSecurityTest.Probe.class})
@org.springframework.test.context.ActiveProfiles("change-security-probe")
class ChangeSecurityTest {
    @Autowired MockMvc mvc;

    @org.springframework.context.annotation.Profile("change-security-probe")
    @RestController
    static class Probe {
        @PostMapping("/api/changes/webhook")
        ResponseEntity<Void> receive() { return ResponseEntity.noContent().build(); }
    }

    @Test void administratorSessionCannotPostChangeEvents() throws Exception {
        mvc.perform(post("/api/changes/webhook").with(user("admin").roles("ADMIN"))
                        .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test void ingestionBearerCredentialWorksWithoutSessionCsrf() throws Exception {
        mvc.perform(post("/api/changes/webhook")
                        .header("Authorization", "Bearer test-ingestion-token-at-least-thirty-two-characters")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/changes/webhook")
                        .header("Authorization", "Bearer test-ingestion-token-at-least-thirty-two-characters"))
                .andExpect(status().isUnauthorized());
    }
}
