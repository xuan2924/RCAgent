package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Webhook SPI for one-shot remediation dispatch. The local adapter targets mock-source; production
 * can replace it with an ITSM endpoint. Implementations must make at most one external call for a
 * command: these calls contain side effects and are never automatically replayed.
 */
public interface ActionDispatcher {
    record Command(
            UUID requestId,
            UUID taskId,
            UUID runId,
            String service,
            String action,
            JsonNode parameters,
            String fingerprint,
            String requestedBy,
            String decidedBy,
            Instant decidedAt,
            Instant deadlineAt) {}

    /** {@code state} is one of DISPATCHED, FAILED (confirmed rejection) or UNCERTAIN. */
    record Result(String state, String receipt, String failure) {
        public static Result dispatched(String receipt) {
            return new Result("DISPATCHED", receipt, null);
        }

        public static Result rejected(String failure) {
            return new Result("FAILED", null, failure);
        }

        public static Result uncertain(String failure) {
            return new Result("UNCERTAIN", null, failure);
        }
    }

    boolean configured();

    Result dispatch(Command command);
}
