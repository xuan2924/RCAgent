package io.rcagent.telemetry;

import java.util.List;

public interface MetricStore {
    void append(List<MetricSample> samples);
    List<MetricObservation> query(MetricQuery query);
}
