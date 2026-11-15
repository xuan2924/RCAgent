package io.rcagent.telemetry;

import java.time.Instant;

public record MetricObservation(Instant timestamp,MetricIdentity identity,double value,long sampleCount) {}
