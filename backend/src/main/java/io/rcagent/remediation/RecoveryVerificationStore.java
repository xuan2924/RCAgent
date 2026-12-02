package io.rcagent.remediation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Short transactions around conditional SQL. Claiming is a single statement; ClickHouse queries run
 * outside every transaction and the appended version is its own atomic insert.
 */
@Service
public class RecoveryVerificationStore {
    private static final int MAX_REASON = 200;

    private final RecoveryVerificationMapper mapper;

    public RecoveryVerificationStore(RecoveryVerificationMapper mapper) {
        this.mapper = mapper;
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
        return mapper.append(
                requestId,
                taskId,
                ruleKey,
                windowStart,
                windowEnd,
                verdict,
                truncate(reason),
                observations);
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
