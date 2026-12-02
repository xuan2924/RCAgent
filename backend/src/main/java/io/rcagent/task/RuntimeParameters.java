package io.rcagent.task;

/** Versioned scheduling parameters. Numeric only: no free-form prompt is ever stored here. */
public record RuntimeParameters(int leaseSeconds, int timeoutSeconds, int maxAttempts) {
    public RuntimeParameters {
        if (leaseSeconds < 30) throw new IllegalArgumentException("leaseSeconds must be >= 30");
        if (timeoutSeconds < 60 || timeoutSeconds > 600)
            throw new IllegalArgumentException("timeoutSeconds must be within 60..600");
        if (maxAttempts < 1 || maxAttempts > 10)
            throw new IllegalArgumentException("maxAttempts must be within 1..10");
    }
}
