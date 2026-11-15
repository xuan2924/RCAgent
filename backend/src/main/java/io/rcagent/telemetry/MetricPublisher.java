package io.rcagent.telemetry;

import java.util.List;

@FunctionalInterface
public interface MetricPublisher { void publish(List<MetricSample> samples); }
