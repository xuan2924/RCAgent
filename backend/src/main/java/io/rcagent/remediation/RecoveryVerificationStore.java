package io.rcagent.remediation;

import io.rcagent.outbox.OutboundEventRecorder;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Short transactions around conditional SQL. Claiming is a single statement; ClickHouse queries run
 * outside every transaction and the appended version is its own atomic insert.
 */
@Service
public class RecoveryVerificationStore {
    private static final int MAX_REASON = 200;

    private final RecoveryVerificationMapper mapper;
    private final OutboundEventRecorder events;

    public RecoveryVerificationStore(
            RecoveryVerificationMapper mapper, OutboundEventRecorder events) {
        this.mapper = mapper;
        this.events = events;
    }

    @Transactional
    public int scheduleMissing(int initialDelaySeconds) {
        return mapper.scheduleMissing(initialDelaySeconds);
    }

    /** Claims due jobs with one per-batch lock token; the token fences every later state update. */
    public List<RecoveryVerificationJob> claimDue(int limit, int leaseSeconds) {
        UUID token = UUID.randomUUID();
        return mapper.claimDue(limit, leaseSeconds, token).stream()
                .map(
                        row ->
                                new RecoveryVerificationJob(
                                        row.requestId(),
                                        row.taskId(),
                                        row.service(),
                                        row.action(),
                                        row.attempts(),
                                        row.dispatchedAt(),
                                        row.receipt(),
                                        token))
                .toList();
    }

    /**
     * Appends the version and advances the schedule in one transaction fenced by the claim token.
     * A worker whose lease expired mid-observation returns false and writes nothing, so a slow
     * re-query can never duplicate a verdict or an outbound event.
     */
    @Transactional
    public boolean recordVerdict(
            RecoveryVerificationJob job,
            String ruleKey,
            Instant windowStart,
            Instant windowEnd,
            String verdict,
            String reason,
            String observations,
            int intervalSeconds,
            boolean terminal) {
        if (mapper.lockClaim(job.requestId(), job.lockToken()) == null) return false;
        appendVersion(
                job.requestId(),
                job.taskId(),
                ruleKey,
                windowStart,
                windowEnd,
                verdict,
                reason,
                observations);
        if (mapper.finish(job.requestId(), job.lockToken(), verdict, intervalSeconds, terminal)
                != 1) {
            throw new IllegalStateException("Recovery claim expired inside its transaction");
        }
        return true;
    }

    @Transactional
    public int appendVersion(
            UUID requestId,
            UUID taskId,
            String ruleKey,
            Instant windowStart,
            Instant windowEnd,
            String verdict,
            String reason,
            String observations) {
        int version =
                mapper.append(
                        requestId,
                        taskId,
                        ruleKey,
                        windowStart,
                        windowEnd,
                        verdict,
                        truncate(reason),
                        observations);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId.toString());
        payload.put("requestId", requestId.toString());
        payload.put("version", version);
        payload.put("verdict", verdict);
        payload.put("ruleKey", ruleKey);
        payload.put("windowStart", windowStart.toString());
        payload.put("windowEnd", windowEnd.toString());
        payload.put("reason", truncate(reason));
        events.record("RECOVERY_VERIFICATION", requestId.toString(), "RECOVERY_VERIFIED", payload);
        return version;
    }

    @Transactional
    public int finish(
            UUID requestId, UUID token, String verdict, int intervalSeconds, boolean terminal) {
        return mapper.finish(requestId, token, verdict, intervalSeconds, terminal);
    }

    @Transactional
    public int release(UUID requestId, UUID token) {
        return mapper.release(requestId, token);
    }

    public List<RecoveryVerificationMapper.Row> history(UUID task, UUID request) {
        return mapper.history(task, request);
    }

    private static String truncate(String reason) {
        if (reason == null) return null;
        return reason.length() <= MAX_REASON ? reason : reason.substring(0, MAX_REASON);
    }
}
