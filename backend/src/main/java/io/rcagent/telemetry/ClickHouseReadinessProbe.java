package io.rcagent.telemetry;

import org.springframework.stereotype.Component;

/** Reuses bounded read contracts; presence of a sample never depends on its numerical value. */
@Component
public class ClickHouseReadinessProbe implements DataReadiness.Probe {
    private final LogQueries logs;
    private final MetricQueries metrics;
    private final TraceQueries traces;
    public ClickHouseReadinessProbe(LogQueries logs,MetricQueries metrics,TraceQueries traces) {
        this.logs=logs; this.metrics=metrics; this.traces=traces;
    }
    @Override public boolean observed(DataReadiness.Target target,DataReadiness.Signal signal) {
        return switch (signal) {
            case LOGS -> !logs.query(new LogQuery(target.service(),null,target.start(),target.end(),null,null,1,0)).rows().isEmpty();
            case METRICS -> metrics.query(new MetricQuery(target.service(),target.metric().name(),target.metric().kind(),null,
                    target.start(),target.end(),MetricAggregation.RAW,1,1)).series().stream().anyMatch(series -> !series.points().isEmpty());
            case TRACES -> !traces.search(new TraceSearch(target.service(),null,target.start(),target.end(),null,1)).traces().isEmpty();
        };
    }
}
