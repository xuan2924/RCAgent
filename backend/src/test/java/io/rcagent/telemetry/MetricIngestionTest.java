package io.rcagent.telemetry;

import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class MetricIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void acceptsZeroButRejectsMissingNanAndNegativeCounters() {
        var accepted=new ArrayList<MetricSample>();
        var service=new MetricIngestion(accepted::addAll,validators.getValidator());
        var zero=sample(0.0,MetricKind.GAUGE);
        assertThat(service.accept(List.of(zero)).accepted()).isEqualTo(1);
        assertThat(accepted.getFirst().value()).isZero();
        for (var invalid:List.of(sample(null,MetricKind.GAUGE),sample(Double.NaN,MetricKind.GAUGE),sample(-1.0,MetricKind.COUNTER)))
            assertThatThrownBy(() -> service.accept(List.of(invalid))).isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(accepted).containsExactly(zero);
    }
    private MetricSample sample(Double value,MetricKind kind) {
        return new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",kind,"1",Map.of("route","/orders"),value);
    }
}
