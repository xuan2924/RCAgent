package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Zero-thread-per-verification state machine: a bounded poll claims due work with a conditional
 * update, performs the ClickHouse re-query without a transaction, then appends a version and advances
 * the schedule in short transactions. A single unreadable or failing record is isolated to its job.
 */
@Component
public class RecoveryVerificationWorker {
    private static final Logger LOG =
            LoggerFactory.getLogger(RecoveryVerificationWorker.class);
    private static final int MAX_REASON = 200;

    private final RecoveryVerificationStore store;
    private final RecoveryVerifier verifier;
    private final RecoveryProperties properties;
    private final Clock clock;
    private final ObjectMapper json;

    public RecoveryVerificationWorker(
            RecoveryVerificationStore store,
            RecoveryVerifier verifier,
            RecoveryProperties properties,
            @Qualifier("recoveryClock") Clock clock,
            ObjectMapper json) {
        this.store = store;
        this.verifier = verifier;
        this.properties = properties;
        this.clock = clock;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${rcagent.recovery.poll-millis:1000}")
    public void tick() {
        if (!properties.enabled()) return;
        try {
            drain();
        } catch (RuntimeException unavailable) {
            // The next tick retries; a failed poll must not cancel the schedule.
            LOG.warn(
                    "Recovery verification poll failed ({})",
                    unavailable.getClass().getSimpleName());
        }
    }

    /** Reconciles missing jobs, claims a bounded batch and processes each independently. */
    public int drain() {
        store.scheduleMissing(properties.initialDelaySeconds());
        List<RecoveryVerificationJob> jobs =
                store.claimDue(properties.batchSize(), properties.leaseSeconds());
        int processed = 0;
        for (RecoveryVerificationJob job : jobs) {
            process(job);
            processed++;
        }
        return processed;
    }

    private void process(RecoveryVerificationJob job) {
        Instant end = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant start = end.minusSeconds(properties.observationSeconds());
        if (job.dispatchedAt() != null) {
            Instant dispatch = job.dispatchedAt().truncatedTo(ChronoUnit.MILLIS);
            if (dispatch.isAfter(start)) start = dispatch;
        }
        if (!start.isBefore(end)) start = end.minusMillis(1);
        RecoveryVerdict verdict;
        try {
            verdict = verifier.verify(job.service(), job.action(), start, end);
        } catch (RuntimeException failure) {
            verdict = failed(failure, start, end);
        }
        if (verdict == null) verdict = failed(new IllegalStateException("empty verdict"), start, end);
        boolean terminal =
                RecoveryVerdict.RECOVERED.equals(verdict.verdict())
                        || job.attempts() + 1 >= properties.maxChecks();
        try {
            // One transaction: the claim fence, the append-only version, its outbound event and the
            // schedule advance commit together. A lost lease returns false and writes nothing.
            boolean recorded =
                    store.recordVerdict(
                            job,
                            properties.ruleSetKey(),
                            start,
                            end,
                            verdict.verdict(),
                            reason(verdict.reason()),
                            write(verdict),
                            properties.intervalSeconds(),
                            terminal);
            if (!recorded) {
                LOG.info(
                        "Recovery verification for request {} lost its lease before persistence;"
                                + " another worker owns the verdict",
                        job.requestId());
            }
        } catch (RuntimeException persistenceFailure) {
            LOG.warn(
                    "Recovery verification could not be persisted for request {} ({})",
                    job.requestId(),
                    persistenceFailure.getClass().getSimpleName());
            release(job);
        }
    }

    private void release(RecoveryVerificationJob job) {
        try {
            store.release(job.requestId(), job.lockToken());
        } catch (RuntimeException releaseFailure) {
            // The lease expires and another worker retries; never let this stop the remaining batch.
            LOG.warn(
                    "Recovery verification claim release failed for request {} ({})",
                    job.requestId(),
                    releaseFailure.getClass().getSimpleName());
        }
    }

    private RecoveryVerdict failed(RuntimeException failure, Instant start, Instant end) {
        var observations = json.createObjectNode();
        observations.put("windowStart", start.toString());
        observations.put("windowEnd", end.toString());
        String code =
                failure instanceof BusinessException business
                        ? business.code()
                        : failure.getClass().getSimpleName();
        observations.put("failure", code);
        return new RecoveryVerdict(
                RecoveryVerdict.INSUFFICIENT_DATA, reason("VERIFICATION_FAILED:" + code), observations);
    }

    private String write(RecoveryVerdict verdict) {
        try {
            return json.writeValueAsString(verdict.observations());
        } catch (JsonProcessingException impossible) {
            return "{\"failure\":\"OBSERVATIONS_UNSERIALIZABLE\"}";
        }
    }

    private static String reason(String value) {
        if (value == null) return null;
        return value.length() <= MAX_REASON ? value : value.substring(0, MAX_REASON);
    }
}
