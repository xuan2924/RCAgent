package io.rcagent.remediation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Lightweight orphan reconciliation. Approval waiting itself never depends on a timer, but a
 * process that dies after the consume CAS (or a user who never revisits an expired request) would
 * otherwise leave a non-terminal row forever. Each branch is isolated: one failing statement never
 * skips the other, and the next tick retries.
 */
@Component
public class RemediationOrphanSweeper {
    private static final Logger LOG = LoggerFactory.getLogger(RemediationOrphanSweeper.class);

    private final RemediationRequestStore store;
    private final RemediationSweepProperties properties;

    public RemediationOrphanSweeper(
            RemediationRequestStore store, RemediationSweepProperties properties) {
        this.store = store;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${rcagent.remediation.sweep.poll-millis:30000}")
    public void tick() {
        sweep();
    }

    /** Returns the number of rows advanced; callers/tests can run it without the scheduler. */
    public int sweep() {
        int advanced = 0;
        try {
            int expired = store.expireOverdue(properties.batchSize());
            if (expired > 0) {
                LOG.info("Remediation sweep expired {} overdue approval(s)", expired);
            }
            advanced += expired;
        } catch (RuntimeException unavailable) {
            LOG.warn(
                    "Remediation expiry sweep failed ({})",
                    unavailable.getClass().getSimpleName());
        }
        try {
            int reconciled =
                    store.reconcileStaleConsumed(
                            properties.consumedTimeoutSeconds(), properties.batchSize());
            if (reconciled > 0) {
                LOG.warn(
                        "Remediation sweep advanced {} stale consumed request(s) to UNCERTAIN",
                        reconciled);
            }
            advanced += reconciled;
        } catch (RuntimeException unavailable) {
            LOG.warn(
                    "Remediation consumed reconciliation failed ({})",
                    unavailable.getClass().getSimpleName());
        }
        return advanced;
    }
}
