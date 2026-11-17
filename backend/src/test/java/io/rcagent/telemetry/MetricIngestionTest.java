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
    @Test void acceptedTimesLeaveRoomForThirtyDayDateTimeExpiry() {
        var accepted=new ArrayList<MetricSample>();
        var service=new MetricIngestion(accepted::addAll,validators.getValidator());
        Instant last=Instant.parse("2105-12-31T23:59:59.999Z");
        for (Instant time:List.of(Instant.EPOCH,last))
            service.accept(List.of(new MetricSample(UUID.randomUUID(),time,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(),0.0)));
        assertThat(last.plusSeconds(30L*86400)).isBefore(Instant.parse("2106-02-07T06:28:15Z"));
        for (Instant invalid:List.of(Instant.parse("1969-12-31T23:59:59Z"),Instant.parse("2106-01-01T00:00:00Z")))
            assertThatThrownBy(() -> service.accept(List.of(new MetricSample(UUID.randomUUID(),invalid,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(),0.0))))
                    .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(accepted).hasSize(2);
    }
    @Test void rejectsHighCardinalityIdentifiersAndOversizedLabels() {
        var service=new MetricIngestion(samples -> fail("must not publish invalid labels"),validators.getValidator());
        for(String key:List.of("trace_id","span_id","request_id","user_id","TRACE_ID")) {
            var sample=new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",MetricKind.COUNTER,"1",Map.of(key,"abc"),1.0);
            assertThatThrownBy(() -> service.accept(List.of(sample))).isInstanceOf(io.rcagent.common.BusinessException.class);
        }
        assertThat(MetricIngestion.safeLabels(Map.of("route","x".repeat(257)))).isFalse();
        var labels=new HashMap<String,String>();
        for(int i=0;i<17;i++) labels.put("label"+i,"value");
        assertThat(MetricIngestion.safeLabels(labels)).isFalse();
        assertThat(MetricIngestion.safeLabels(Map.of("route","/orders"))).isTrue();
    }
    private MetricSample sample(Double value,MetricKind kind) {
        return new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",kind,"1",Map.of("route","/orders"),value);
    }
}
