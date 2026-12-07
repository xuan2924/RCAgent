package io.rcagent.agent.model;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;
import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Deterministic retry delays: jitter is clamped and Retry-After overrides the exponential schedule. */
class ModelGatewayRetryTest {
    private static ModelProperties properties(int attempts, long initial, double multiplier) {
        return new ModelProperties(
                "http://primary.invalid", "test-placeholder-primary-key", "", "", "",
                attempts, initial, multiplier, 99, 30, 1_000_000, BigDecimal.ONE,
                BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @Test void transientFailuresUseHalfToFullExponentialJitter() {
        var delays = new ArrayList<Long>();
        ModelTransport failing = (endpoint, request) -> {
            throw ModelCallException.transientFailure("MODEL_PROVIDER_FAILED");
        };
        var gateway = new ModelGateway(properties(3, 100, 2.0), failing, () -> 0.0, delays::add);
        assertThatThrownBy(() -> gateway.chat(new ModelEndpoint("http://primary.invalid", "key", "m"),
                endpoint -> "{}"))
                .isInstanceOf(BusinessException.class);
        assertThat(delays).containsExactly(50L, 100L);
    }

    @Test void retryAfterHeaderOverridesTheComputedBackoff() {
        var delays = new ArrayList<Long>();
        ModelTransport failing = (endpoint, request) -> {
            throw ModelCallException.transientFailure("MODEL_PROVIDER_FAILED", 1_500L);
        };
        var gateway = new ModelGateway(properties(2, 100, 2.0), failing, () -> 0.0, delays::add);
        assertThatThrownBy(() -> gateway.chat(new ModelEndpoint("http://primary.invalid", "key", "m"),
                endpoint -> "{}"));
        assertThat(delays).containsExactly(1_500L);
    }

    @Test void retryAfterParsesDeltaSecondsAndHttpDates() {
        assertThat(RestModelTransport.retryAfterMillis("2")).isEqualTo(2_000);
        assertThat(RestModelTransport.retryAfterMillis("0.5")).isEqualTo(500);
        assertThat(RestModelTransport.retryAfterMillis("not-a-date")).isNull();
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now().plusSeconds(2));
        assertThat(RestModelTransport.retryAfterMillis(date)).isBetween(0L, 3_000L);
    }

    @Test void jitterNeverSleepsLongerThanTheConfiguredExponentialBase() {
        var delays = new ArrayList<Long>();
        ModelTransport failing = (endpoint, request) -> {
            throw ModelCallException.transientFailure("MODEL_PROVIDER_FAILED");
        };
        var gateway = new ModelGateway(properties(2, 100, 2.0), failing, () -> 1.0, delays::add);
        assertThatThrownBy(() -> gateway.chat(new ModelEndpoint("http://primary.invalid", "key", "m"),
                endpoint -> "{}"));
        assertThat(delays).containsExactly(100L);
    }
}
