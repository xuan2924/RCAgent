package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.ObservationRedaction;

import org.junit.jupiter.api.Test;

class ObservationRedactionTest {
    @Test
    void handlesEscapedQuotesBackslashesAndIncompleteQuotedCredentials() {
        assertThat(ObservationRedaction.redact("password=\"prefix\\\"tail\\\\end\" trace_id=abc"))
                .isEqualTo("password=[REDACTED] trace_id=abc");
        assertThat(ObservationRedaction.redact("password='prefix\\'tail' span_id=def"))
                .isEqualTo("password=[REDACTED] span_id=def");
        assertThat(ObservationRedaction.redact("password=\"unterminated credential"))
                .isEqualTo("password=[REDACTED]");
        assertThat(ObservationRedaction.redact("password=\"" + "x".repeat(16000) + "\""))
                .isEqualTo("password=[REDACTED]");
    }

    @Test
    void jsonStringValuesKeepTheirQuotesSoTheDocumentStillParses() throws Exception {
        String input =
                "{\"password\":\"secret-value\",\"api_key\":\"abc12345\",\"nested\":{\"token\":\"xyz98765\"},\"safe\":\"ok\"}";
        String redacted = ObservationRedaction.redact(input);
        var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(redacted);
        assertThat(node.path("password").asText()).isEqualTo("[REDACTED]");
        assertThat(node.path("api_key").asText()).isEqualTo("[REDACTED]");
        assertThat(node.path("nested").path("token").asText()).isEqualTo("[REDACTED]");
        assertThat(node.path("safe").asText()).isEqualTo("ok");
    }

    @Test
    void redactsBrokerDatastoreConnectionStringsAndCloudTokens() {
        String input =
                "redis://cache-user:cache-pass@redis:6379 amqp://mq-user:mq-pass@rabbit:5672 "
                        + "clickhouse://ch-user:ch-pass@clickhouse:8123 mongodb+srv://m-user:m-pass@cluster "
                        + "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.token.value";
        String redacted = ObservationRedaction.redact(input);
        assertThat(redacted)
                .doesNotContain("cache-pass", "mq-pass", "ch-pass", "m-pass", "eyJhbGci")
                .contains("[REDACTED]");
        // Concatenated so the repository secret scanner does not treat this fixture as a real key.
        String token = "sk-" + "abcdefghijklmnopqrstuvwxyz012345";
        assertThat(ObservationRedaction.redact("key=" + token)).doesNotContain(token);
    }
}
