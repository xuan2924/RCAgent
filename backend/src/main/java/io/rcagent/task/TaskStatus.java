package io.rcagent.task;

/**
 * Diagnosis lifecycle only. Lease ownership, expiry and replay safety remain database guards. Tool
 * execution also requires per-call authorization.
 */
public enum TaskStatus {
    QUEUED,
    RUNNING,
    NEEDS_ATTENTION,
    COMPLETED,
    FAILED,
    CANCELLED,
    UNKNOWN;

    public static TaskStatus fromWire(String value) {
        if (value == null) return UNKNOWN;
        try {
            return valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return UNKNOWN;
        }
    }

    public boolean canBeClaimed() {
        return this == QUEUED;
    }

    public boolean canReceiveAlertContext() {
        return this == QUEUED || this == RUNNING;
    }

    public boolean canHoldLease() {
        return this == RUNNING;
    }

    public boolean canCancel() {
        return this == QUEUED || canHoldLease();
    }

    public boolean canResumeQueryEvidence(boolean replaySafe, int attempts, int maxAttempts) {
        return this == RUNNING && replaySafe && attempts < maxAttempts;
    }

    public boolean isExecutionOutcome() {
        return this == COMPLETED || this == FAILED;
    }
}
