package io.rcagent.telemetry;

import java.util.List;

public interface MetricStore {
    void append(List<MetricSample> samples);
    List<MetricObservation> query(MetricQuery query);
    /** Bounded multi-selection query; adapters must not silently fall back to N network calls. */
    default List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
        throw new UnsupportedOperationException("Batch metric queries not implemented by this adapter");
    }
}
