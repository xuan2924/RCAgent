package io.rcagent.task;

/** Diagnosis lifecycle only. Lease ownership, expiry and replay safety remain database guards. */
public enum TaskStatus {
    QUEUED, RUNNING, WAITING_APPROVAL, NEEDS_ATTENTION, COMPLETED, FAILED, CANCELLED, UNKNOWN;

    public static TaskStatus fromWire(String value) {
        if (value == null) return UNKNOWN;
        try { return valueOf(value); }
        catch (IllegalArgumentException ignored) { return UNKNOWN; }
    }
    public boolean canBeClaimed() { return this == QUEUED; }
    public boolean canExecuteTools() { return this == RUNNING; }
    public boolean canReceiveAlertContext() {
        return this == QUEUED || this == RUNNING || this == WAITING_APPROVAL || this == NEEDS_ATTENTION;
    }
    public boolean canHoldLease() { return this == RUNNING || this == WAITING_APPROVAL; }
    public boolean canCancel() { return this == QUEUED || canHoldLease(); }
    public boolean canResumeQueryEvidence(boolean replaySafe, int attempts, int maxAttempts) {
        return this == RUNNING && replaySafe && attempts < maxAttempts;
    }
    public boolean isExecutionOutcome() { return this == COMPLETED || this == FAILED; }
}
