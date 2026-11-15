package io.rcagent.mock;

public interface TelemetryPublisher {
    enum Signal { LOGS, METRICS, TRACES }
    enum Outcome {
        ACCEPTED, ACCEPTED_WITH_WARNING, PARTIAL_REJECTED, REJECTED, UNCERTAIN, INTERNAL_ERROR, EXHAUSTED;
        public boolean retryable() { return this==UNCERTAIN || this==INTERNAL_ERROR; }
        public boolean accepted() { return this==ACCEPTED || this==ACCEPTED_WITH_WARNING; }
    }
    Outcome publish(Signal signal,ScenarioFrame frame);
}
