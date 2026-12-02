package io.rcagent.remediation;

/**
 * Durable remediation approval/dispatch states. Wire names match the database CHECK constraint;
 * all transitions are still enforced by conditional SQL, this type only centralises their meaning.
 */
public enum RemediationState {
    PENDING,
    APPROVED,
    REJECTED,
    EXPIRED,
    CONSUMED,
    DISPATCHED,
    UNCERTAIN,
    FAILED;

    /** Returns null for an unknown wire value so callers can map it to their own conflict code. */
    public static RemediationState fromWire(String value) {
        if (value == null) return null;
        try {
            return valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    public static RemediationState decided(String decision) {
        return "APPROVE".equals(decision) ? APPROVED : REJECTED;
    }

    public boolean dispatchResult() {
        return this == DISPATCHED || this == FAILED || this == UNCERTAIN;
    }

    public boolean terminal() {
        return this == REJECTED || this == EXPIRED || dispatchResult();
    }

    public String wire() {
        return name();
    }
}
