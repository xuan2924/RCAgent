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
}
