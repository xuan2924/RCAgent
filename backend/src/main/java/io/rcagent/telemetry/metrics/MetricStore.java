package io.rcagent.telemetry.metrics;

import java.time.Instant;
import java.util.List;

/** Read seam for metric time series and server-side analysis. Two adapters prove the seam: ClickHouse and Prometheus. */
public interface MetricStore {
    List<MetricObservation> query(MetricQuery query);

    /** Bounded multi-selection query; adapters must not silently fall back to N sequential network calls. */
    List<List<MetricObservation>> queryBatch(List<MetricQuery> queries);

    /** Reset-aware increase per series, computed server-side by production adapters. */
    default List<MetricQueries.CounterChange> counterChanges(MetricQuery query) {
        return MetricAnalysis.counterChanges(query(query), query.limit());
    }

    /** Window means per series, computed server-side by production adapters. */
    default List<MetricQueries.GaugeMean> gaugeMeans(MetricQuery query) {
        return MetricAnalysis.gaugeMeans(query(query), query.limit());
    }

    /** Cumulative bucket increases per `le` series; one bounded row per bucket instead of one row per sample. */
    default List<BucketIncrease> bucketIncreases(MetricQuery query) {
        return MetricAnalysis.bucketIncreases(query(query), query.limit());
    }

    default List<MetricQueries.Quantiles> histogramQuantiles(MetricQuery query) {
        return MetricAnalysis.quantiles(bucketIncreases(query));
    }

    record BucketIncrease(MetricIdentity identity, Double increase, int samples, Instant first, Instant last) {}
}
