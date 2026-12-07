package io.rcagent.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.concurrent.*;

/**
 * The webhook ingress budget is configuration, not a hard-coded pair: with the shipped default of 16, sixteen
 * requests may be in flight and the seventeenth fails fast with the retryable ALERT_BUSY code.
 */
@WebMvcTest(
        controllers = AlertWebhookConcurrencyTest.Probe.class,
        properties = {
            "rcagent.alerts.token=test-alert-webhook-token-at-least-32-characters",
            "rcagent.alerts.previous-token=",
            "rcagent.alerts.max-concurrent-webhooks=16",
            "rcagent.ingestion.token=test-ingestion-token-at-least-32-characters",
            "rcagent.ingestion.previous-token=",
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import({SecurityConfig.class, AlertSecurity.class, AlertWebhookConcurrencyTest.Probe.class})
@org.springframework.test.context.ActiveProfiles("alert-concurrency-probe")
class AlertWebhookConcurrencyTest {
    @Autowired MockMvc mvc;

    @org.springframework.context.annotation.Profile("alert-concurrency-probe")
    @RestController
    static class Probe {
        static final CountDownLatch admitted = new CountDownLatch(16);
        static final CountDownLatch release = new CountDownLatch(1);

        @PostMapping("/api/alerts/webhook")
        ResponseEntity<Void> receive() throws InterruptedException {
            admitted.countDown();
            release.await(10, TimeUnit.SECONDS);
            return ResponseEntity.noContent().build();
        }
    }

    @Test
    void sixteenWebhooksRunConcurrentlyAndTheSeventeenthIsBusy() throws Exception {
        var pool = new ThreadPoolExecutor(16, 16, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64));
        try {
            var responses = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 16; i++) {
                responses.add(pool.submit(() -> mvc.perform(post("/api/alerts/webhook")
                                .header("Authorization", "Bearer test-alert-webhook-token-at-least-32-characters")
                                .contentType("application/json").content("{}"))
                        .andReturn().getResponse().getStatus()));
            }
            assertThat(Probe.admitted.await(5, TimeUnit.SECONDS))
                    .as("all 16 configured webhook slots are admitted").isTrue();

            mvc.perform(post("/api/alerts/webhook")
                            .header("Authorization", "Bearer test-alert-webhook-token-at-least-32-characters")
                            .contentType("application/json").content("{}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("ALERT_BUSY"));

            Probe.release.countDown();
            for (var response : responses) assertThat(response.get(10, TimeUnit.SECONDS)).isEqualTo(204);
        } finally {
            Probe.release.countDown();
            pool.shutdownNow();
        }
    }
}
