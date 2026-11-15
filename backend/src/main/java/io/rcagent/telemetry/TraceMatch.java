package io.rcagent.telemetry;

import java.time.Instant;

public record TraceMatch(String traceId,Instant firstSeen,Instant lastSeen,long matchedSpanCount,long matchedErrorCount) {}
