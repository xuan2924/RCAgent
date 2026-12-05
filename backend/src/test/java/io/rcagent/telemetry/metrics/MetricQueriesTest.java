package io.rcagent.telemetry.metrics;

import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricQueriesTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    private final Instant start=Instant.parse("2026-01-01T00:00:10Z");
    @Test void preservesZeroAndUnitsAndMarksPartialEdgeBucketsWithoutFillingGaps() {
        var store=mock(MetricStore.class);
        var ms=new MetricIdentity("orders","one","latency",MetricKind.GAUGE,"ms",Map.of("route","/"));
        var seconds=new MetricIdentity("orders","one","latency",MetricKind.GAUGE,"s",Map.of("route","/"));
        when(store.query(any())).thenReturn(List.of(new MetricObservation(start.minusSeconds(10),ms,0.0,2),new MetricObservation(start.plusSeconds(110),seconds,2.0,1)));
        var result=new MetricQueries(store,validators.getValidator()).query(query(MetricKind.GAUGE,MetricAggregation.AVG));
        assertThat(result.series()).hasSize(2);
        assertThat(result.series().getFirst().points().getFirst().value()).isZero();
        assertThat(result.series().getFirst().points().getFirst().partial()).isTrue();
        assertThat(result.series().get(1).points()).hasSize(1);
        assertThat(result.series().get(1).identity().unit()).isEqualTo("s");
    }
    @Test void missingSamplesAreNotZeroAndCountersCannotBeAveraged() {
        var store=mock(MetricStore.class);
        when(store.query(any())).thenReturn(List.of());
        var service=new MetricQueries(store,validators.getValidator());
        assertThat(service.query(query(MetricKind.GAUGE,MetricAggregation.RAW)).state()).isEqualTo("NO_DATA");
        assertThatThrownBy(() -> service.query(query(MetricKind.COUNTER,MetricAggregation.AVG))).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void theExclusiveUpperEndpointCanQueryTheFinalSupportedMillisecond() {
        var store=mock(MetricStore.class);
        when(store.query(any())).thenReturn(List.of());
        var service=new MetricQueries(store,validators.getValidator());
        Instant end=Instant.parse("2106-01-01T00:00:00Z");
        assertThat(service.query(new MetricQuery("orders","latency",MetricKind.GAUGE,null,end.minusMillis(1),end,MetricAggregation.RAW,60,100)).state()).isEqualTo("NO_DATA");
        verify(store).query(any());
    }
    @Test void subMillisecondCounterPointsInOneStoredMillisecondYieldARateInsteadOfAmbiguity() {
        var store=mock(MetricStore.class);
        var id=new MetricIdentity("orders","one","requests",MetricKind.COUNTER,"1",Map.of("source","mock"));
        var sameMillisecond=start.plusSeconds(10);
        when(store.query(any())).thenReturn(List.of(new MetricObservation(sameMillisecond,id,5.0,1),new MetricObservation(sameMillisecond,id,7.0,1),
                new MetricObservation(start.plusSeconds(20),id,10.0,1)));
        var changes=new MetricQueries(store,validators.getValidator()).counterChanges(query(MetricKind.COUNTER,MetricAggregation.RAW));
        assertThat(changes).hasSize(1);
        assertThat(changes.getFirst().samples()).isEqualTo(2);
        assertThat(changes.getFirst().resets()).isZero();
        assertThat(changes.getFirst().increase()).isEqualTo(3.0);
        assertThat(changes.getFirst().rate()).isEqualTo(0.3);
    }
    private MetricQuery query(MetricKind kind,MetricAggregation aggregation) {
        return new MetricQuery("orders","latency",kind,null,start,start.plusSeconds(120),aggregation,60,100);
    }
}
