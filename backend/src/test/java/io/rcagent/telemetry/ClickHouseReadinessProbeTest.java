package io.rcagent.telemetry;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClickHouseReadinessProbeTest {
    @Test void absentLogsAndSampledTracesRemainUnobservedWithBoundedQueries() {
        var logs=mock(LogQueries.class); var metrics=mock(MetricQueries.class); var traces=mock(TraceQueries.class);
        var start=Instant.parse("2026-01-01T00:00:00Z"); var end=start.plusSeconds(60);
        var target=new DataReadiness.Target("orders",start,end,Set.of(DataReadiness.Signal.LOGS,DataReadiness.Signal.TRACES),null);
        when(logs.query(any())).thenReturn(new LogQueries.Page(List.of(),false,null,"NO_DATA"));
        when(traces.search(any())).thenReturn(new TraceQueries.SearchResult(List.of(),false,"NO_DATA",start,end,"CLICKHOUSE"));
        var probe=new ClickHouseReadinessProbe(logs,metrics,traces);
        assertThat(probe.observed(target,DataReadiness.Signal.LOGS)).isFalse();
        assertThat(probe.observed(target,DataReadiness.Signal.TRACES)).isFalse();
        verify(logs).query(new LogQuery("orders",null,start,end,null,null,1,0));
        verify(traces).search(new TraceSearch("orders",null,start,end,null,1)); verifyNoInteractions(metrics);
    }
    @Test void zeroCounterIsObservedAndQueriesUseTheRequestedIdentityAndWindow() {
        var logs=mock(LogQueries.class); var metrics=mock(MetricQueries.class); var traces=mock(TraceQueries.class);
        var start=Instant.parse("2026-01-01T00:00:00Z"); var end=start.plusSeconds(60);
        var target=new DataReadiness.Target("orders",start,end,Set.of(DataReadiness.Signal.METRICS),new DataReadiness.MetricSelection("log.error.count",MetricKind.COUNTER));
        var identity=new MetricIdentity("orders","one","log.error.count",MetricKind.COUNTER,"1",Map.of());
        when(metrics.query(any())).thenReturn(new MetricQueries.Result(List.of(new MetricQueries.Series(identity,
                List.of(new MetricQueries.Point(start,0,1,false)))),false,"READY",start,end,MetricAggregation.RAW,1));
        assertThat(new ClickHouseReadinessProbe(logs,metrics,traces).observed(target,DataReadiness.Signal.METRICS)).isTrue();
        verify(metrics).query(new MetricQuery("orders","log.error.count",MetricKind.COUNTER,null,start,end,MetricAggregation.RAW,1,1));
        verifyNoInteractions(logs,traces);
    }
}
