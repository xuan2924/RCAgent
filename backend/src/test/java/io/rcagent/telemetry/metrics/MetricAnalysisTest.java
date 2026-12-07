package io.rcagent.telemetry.metrics;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricAnalysisTest {
    @Test void counterResetsAreMeasuredPerCompleteIdentity() {
        try(var factory=jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var store=mock(MetricStore.class);
            var identity=new MetricIdentity("orders","one","requests",MetricKind.COUNTER,"1",Map.of());
            when(store.query(any())).thenReturn(List.of(
                    new MetricObservation(Instant.EPOCH,identity,100,1),
                    new MetricObservation(Instant.EPOCH.plusSeconds(10),identity,120,1),
                    new MetricObservation(Instant.EPOCH.plusSeconds(20),identity,5,1)));
            when(store.counterChanges(any())).thenAnswer(invocation -> MetricAnalysis.counterChanges(store.query(invocation.getArgument(0)), ((MetricQuery)invocation.getArgument(0)).limit()));
            var queries=new MetricQueries(store,factory.getValidator());
            var query=new MetricQuery("orders","requests",MetricKind.COUNTER,null,Instant.EPOCH,Instant.EPOCH.plusSeconds(30),MetricAggregation.RAW,60,100);
            var change=queries.counterChanges(query).getFirst();
            assertThat(change.increase()).isEqualTo(25);
            assertThat(change.rate()).isEqualTo(1.25);
            assertThat(change.resets()).isEqualTo(1);
            when(store.query(any())).thenReturn(List.of(new MetricObservation(Instant.EPOCH,identity,100,1)));
            assertThat(queries.counterChanges(query).getFirst().rate()).isNull();
        }
    }
    @Test void histogramUsesWindowIncrementsAndRejectsUnalignedBuckets() {
        try(var factory=jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var store=mock(MetricStore.class);
            var rows=new ArrayList<MetricObservation>();
            for(String le:List.of("1.0","2.0","+Inf")) {
                var id=new MetricIdentity("orders","one","duration.bucket",MetricKind.COUNTER,"1",Map.of("le",le));
                rows.add(new MetricObservation(Instant.EPOCH,id,100,1));
                rows.add(new MetricObservation(Instant.EPOCH.plusSeconds(10),id,le.equals("1.0")?105:110,1));
            }
            when(store.query(any())).thenReturn(rows);
            when(store.histogramQuantiles(any())).thenAnswer(invocation -> {
                var query=(MetricQuery)invocation.getArgument(0);
                return MetricAnalysis.quantiles(MetricAnalysis.bucketIncreases(store.query(query),query.limit()));
            });
            var queries=new MetricQueries(store,factory.getValidator());
            var query=new MetricQuery("orders","duration.bucket",MetricKind.COUNTER,null,Instant.EPOCH,Instant.EPOCH.plusSeconds(20),MetricAggregation.RAW,60,100);
            var quantiles=queries.histogramQuantiles(query).getFirst();
            assertThat(quantiles.p50()).isEqualTo(1);
            assertThat(quantiles.p95()).isEqualTo(1.9);
            rows.removeLast();
            assertThatThrownBy(() -> queries.histogramQuantiles(query)).isInstanceOf(io.rcagent.common.BusinessException.class);
        }
    }
    @Test void controlsCannotHideInstructionsInObservedText() {
        assertThat(io.rcagent.common.ObservationRedaction.redact("hello\u0000\u001b\u202e world")).isEqualTo("hello world");
    }
}
