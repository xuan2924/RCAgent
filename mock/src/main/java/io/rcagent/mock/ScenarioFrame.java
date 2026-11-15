package io.rcagent.mock;

import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import java.time.Instant;
import java.util.UUID;

/** Immutable source observations. Retrying a frame must not regenerate times, IDs or counters. */
public record ScenarioFrame(UUID frameId,ScenarioControl.State sourceState,Instant generatedAt,
        ExportLogsServiceRequest logs,ExportMetricsServiceRequest metrics,ExportTraceServiceRequest traces) {}
