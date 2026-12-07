package io.rcagent.telemetry.metrics;

import java.util.List;

/** Ingestion always writes to the built-in hot store; a read-only federated adapter never becomes the write sink. */
public interface MetricWriter {
    void append(List<MetricSample> samples);
}
