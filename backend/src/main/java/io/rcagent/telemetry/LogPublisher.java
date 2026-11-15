package io.rcagent.telemetry;

import java.util.List;

@FunctionalInterface
public interface LogPublisher {
    /** Must not return until the entire validated batch is durably accepted by Kafka. */
    void publish(List<LogEntry> entries);
}
