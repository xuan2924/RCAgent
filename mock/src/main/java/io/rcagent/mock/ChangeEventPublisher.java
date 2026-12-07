package io.rcagent.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Publishes the real deploy/K8s change that explains a scenario switch, through the product webhook. */
@Component
public class ChangeEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(ChangeEventPublisher.class);
    private final URI webhook;
    private final String token;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public ChangeEventPublisher(MockProperties config, ObjectMapper json) {
        this.webhook = config.changeWebhookUrl();
        this.token = config.ingestionToken();
        this.json = json;
    }

    public void publish(ScenarioControl.State state) {
        if (webhook == null) return;
        switch (state.phase()) {
            case ERROR_SPIKE_BAD_DEPLOY -> send(state, "DEPLOY", "发布 mock-orders 1.4.0（错误率飙升）",
                    "模拟发布引入 schema 不匹配，错误率随请求量上升", "1.3.0", "1.4.0");
            case CPU_THROTTLE_PRESSURE -> send(state, "K8S_EVENT", "mock-orders 容器触发 CPU 限流",
                    "Kubernetes 将 CPU limit 降至 100m，P99 延迟升高", "500m", "100m");
            default -> { }
        }
    }

    private void send(ScenarioControl.State state, String changeType, String title, String summary,
                      String versionBefore, String versionAfter) {
        var body = new LinkedHashMap<String, Object>();
        body.put("id", UUID.randomUUID());
        body.put("service", "mock-orders");
        body.put("environment", "prod");
        body.put("changeType", changeType);
        body.put("title", title);
        body.put("summary", summary);
        body.put("versionBefore", versionBefore);
        body.put("versionAfter", versionAfter);
        body.put("actor", "mock-deployer");
        body.put("source", "mock-source");
        body.put("occurredAt", state.changedAt());
        body.put("metadata", Map.of("phase", state.phase().name(), "revision", state.revision()));
        try {
            var request = HttpRequest.newBuilder(webhook).timeout(Duration.ofSeconds(3))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) log.warn("Change webhook returned HTTP {}", response.statusCode());
        } catch (Exception unavailable) {
            // The mock control command remains usable when the product webhook is down.
            log.warn("Change webhook delivery failed: {}", unavailable.getClass().getSimpleName());
        }
    }
}
