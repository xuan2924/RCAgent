package io.rcagent.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Independent lease-based deliverer: claim in a short transaction, call HTTP with no transaction
 * open, then settle in another short transaction. A crashed attempt leaves a reclaimable lease; the
 * same event id is reused so receivers can deduplicate.
 */
@Component
public class OutboundDeliveryWorker {
    private static final Logger LOG = LoggerFactory.getLogger(OutboundDeliveryWorker.class);

    private final OutboundEventStore store;
    private final HttpOutboundEventDelivery delivery;
    private final OutboundDeliveryProperties properties;

    public OutboundDeliveryWorker(
            OutboundEventStore store,
            HttpOutboundEventDelivery delivery,
            OutboundDeliveryProperties properties) {
        this.store = store;
        this.delivery = delivery;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${rcagent.outbound.poll-millis:1000}")
    public void tick() {
        if (!properties.configured()) return;
        try {
            drain();
        } catch (RuntimeException unavailable) {
            // The next poll retries; a failed poll must not cancel the schedule.
            LOG.warn("Outbound delivery poll failed ({})", unavailable.getClass().getSimpleName());
        }
    }

    /** Claims a bounded batch and delivers each event outside any database transaction. */
    public int drain() {
        if (!properties.configured()) return 0;
        var batch = store.claimDue(properties.batchSize(), properties.leaseSeconds());
        for (OutboundEventMapper.Claimed event : batch) {
            try {
                deliver(event);
            } catch (RuntimeException failure) {
                // The claim lease expires and another poll retries; one bad event never blocks
                // the rest of the claimed batch.
                LOG.warn(
                        "Outbound event {} settlement failed ({})",
                        event.eventId(),
                        failure.getClass().getSimpleName());
            }
        }
        return batch.size();
    }

    private void deliver(OutboundEventMapper.Claimed event) {
        var result = delivery.deliver(event);
        if (result.delivered()) {
            if (store.delivered(event.eventId(), event.lockToken()) != 1) {
                LOG.warn(
                        "Outbound event {} was delivered but its claim lease was lost;"
                                + " the receiver must deduplicate by event id",
                        event.eventId());
            }
            return;
        }
        int failedAttempts = event.attempts() + 1;
        boolean terminal = failedAttempts >= properties.maxAttempts();
        long delay = terminal ? 0 : properties.backoffMillis(failedAttempts);
        if (store.failed(
                        event.eventId(),
                        event.lockToken(),
                        terminal,
                        delay,
                        result.failure())
                != 1) {
            LOG.warn(
                    "Outbound event {} failed but its claim lease was lost ({})",
                    event.eventId(),
                    result.failure());
            return;
        }
        if (terminal) {
            LOG.warn(
                    "Outbound event {} reached DEAD after {} attempts ({})",
                    event.eventId(),
                    failedAttempts,
                    result.failure());
        }
    }
}
