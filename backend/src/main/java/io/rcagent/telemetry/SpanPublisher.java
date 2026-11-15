package io.rcagent.telemetry;

import java.util.List;

public interface SpanPublisher { void publish(List<TraceSpan> spans); }
