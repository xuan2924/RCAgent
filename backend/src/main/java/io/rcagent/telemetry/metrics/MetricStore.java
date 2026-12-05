package io.rcagent.telemetry.metrics;

import java.util.List;

public interface MetricStore {
    void append(List<MetricSample> samples);
    List<MetricObservation> query(MetricQuery query);
    /** Bounded multi-selection query; adapters must not silently fall back to N network calls. */
    List<List<MetricObservation>> queryBatch(List<MetricQuery> queries);
}
