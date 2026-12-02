package io.rcagent.alert;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.rcagent.auth.SecurityConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

/** Security-chain test only: the probe never archives or dispatches anything. */
@WebMvcTest(
        controllers = AlertSecurityTest.Probe.class,
        properties = {
            "rcagent.alerts.token=test-alert-webhook-token-at-least-32-characters",
            "rcagent.alerts.previous-token=test-previous-alert-token-at-least-32-characters",
            "rcagent.ingestion.token=test-ingestion-token-at-least-32-characters",
            "rcagent.ingestion.previous-token=",
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import({SecurityConfig.class, AlertSecurity.class, AlertSecurityTest.Probe.class})
@org.springframework.test.context.ActiveProfiles("alert-security-probe")
class AlertSecurityTest {
    @Autowired MockMvc mvc;

    @org.springframework.context.annotation.Profile("alert-security-probe")
    @RestController
    static class Probe {
        @PostMapping("/api/alerts/webhook")
        ResponseEntity<Void> receive() {
            return ResponseEntity.noContent().build();
        }

        @PostMapping("/api/alerts/webhook/{source}")
        ResponseEntity<Void> receiveFrom(@PathVariable String source) {
            return ResponseEntity.noContent().build();
        }
    }

    @Test
    void administratorAndIngestionCredentialsDoNotAuthorizeAlertSubmission() throws Exception {
        mvc.perform(
                        post("/api/alerts/webhook")
                                .with(user("admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/api/alerts/webhook")
                                .header(
                                        "Authorization",
                                        "Bearer test-ingestion-token-at-least-32-characters")
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void currentAndPreviousAlertCredentialsWorkWithoutSessionCsrf() throws Exception {
        for (String token :
                new String[] {
                    "test-alert-webhook-token-at-least-32-characters",
                    "test-previous-alert-token-at-least-32-characters"
                }) {
            mvc.perform(
                            post("/api/alerts/webhook")
                                    .header("Authorization", "Bearer " + token)
                                    .contentType("application/json")
                                    .content("{}"))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    void alertCredentialsDoNotGrantAdministratorReadAccess() throws Exception {
        mvc.perform(
                        get("/api/alerts")
                                .header(
                                        "Authorization",
                                        "Bearer test-alert-webhook-token-at-least-32-characters"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void theWebhookCredentialDoesNotAuthorizeOtherHttpMethodsOnTheSamePath() throws Exception {
        mvc.perform(
                        get("/api/alerts/webhook")
                                .header(
                                        "Authorization",
                                        "Bearer test-alert-webhook-token-at-least-32-characters"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void perSourcePathAcceptsAlertCredentialsWithoutSessionCsrf() throws Exception {
        mvc.perform(
                        post("/api/alerts/webhook/alertmanager")
                                .header("Authorization", "Bearer test-alert-webhook-token-at-least-32-characters")
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void perSourcePathRejectsAdministratorSessionAndIngestionCredential() throws Exception {
        mvc.perform(
                        post("/api/alerts/webhook/alertmanager")
                                .with(user("admin").roles("ADMIN"))
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/api/alerts/webhook/alertmanager")
                                .header("Authorization", "Bearer test-ingestion-token-at-least-32-characters")
                                .contentType("application/json")
                                .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void perSourcePathWebhookCredentialDoesNotAuthorizeGet() throws Exception {
        mvc.perform(
                        get("/api/alerts/webhook/alertmanager")
                                .header("Authorization", "Bearer test-alert-webhook-token-at-least-32-characters"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void oversizedBodiesAreRejectedBeforeTheHandler() throws Exception {
        mvc.perform(
                        post("/api/alerts/webhook")
                                .header(
                                        "Authorization",
                                        "Bearer test-alert-webhook-token-at-least-32-characters")
                                .contentType("application/json")
                                .content("x".repeat(262145)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("ALERT_BATCH_TOO_LARGE"));
    }
}
