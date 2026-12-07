package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricSample;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class MetricIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void acceptsZeroButRejectsMissingNanAndNegativeCounters() {
        var service=new MetricIngestion(validators.getValidator());
        assertThatCode(() -> service.validate(List.of(sample(0.0,MetricKind.GAUGE)))).doesNotThrowAnyException();
        for (var invalid:List.of(sample(null,MetricKind.GAUGE),sample(Double.NaN,MetricKind.GAUGE),sample(-1.0,MetricKind.COUNTER)))
            assertThatThrownBy(() -> service.validate(List.of(invalid))).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void acceptedTimesLeaveRoomForThirtyDayDateTimeExpiry() {
        var service=new MetricIngestion(validators.getValidator());
        Instant last=Instant.parse("2105-12-31T23:59:59.999Z");
        for (Instant time:List.of(Instant.EPOCH,last))
            assertThatCode(() -> service.validate(List.of(new MetricSample(UUID.randomUUID(),time,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(),0.0)))).doesNotThrowAnyException();
        assertThat(last.plusSeconds(30L*86400)).isBefore(Instant.parse("2106-02-07T06:28:15Z"));
        for (Instant invalid:List.of(Instant.parse("1969-12-31T23:59:59Z"),Instant.parse("2106-01-01T00:00:00Z")))
            assertThatThrownBy(() -> service.validate(List.of(new MetricSample(UUID.randomUUID(),invalid,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(),0.0))))
                    .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void rejectsHighCardinalityIdentifiersAndOversizedLabels() {
        var service=new MetricIngestion(validators.getValidator());
        for(String key:List.of("trace_id","span_id","request_id","user_id","TRACE_ID")) {
            var sample=new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(key,"abc"),1.0);
            assertThatThrownBy(() -> service.validate(List.of(sample))).isInstanceOf(io.rcagent.common.BusinessException.class);
        }
        assertThat(MetricIngestion.safeLabels(Map.of("route","x".repeat(513)))).isFalse();
        var labels=new HashMap<String,String>();
        for(int i=0;i<33;i++) labels.put("label"+i,"value");
        assertThat(MetricIngestion.safeLabels(labels)).isFalse();
        assertThat(MetricIngestion.safeLabels(Map.of("route","/orders"))).isTrue();
    }
    private MetricSample sample(Double value,MetricKind kind) {
        return new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",kind,"1",Map.of("route","/orders"),value);
    }
}
