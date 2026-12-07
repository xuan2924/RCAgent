package io.rcagent.remediation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Conditional SQL for the durable verification schedule and the append-only verdict history. */
@Mapper
public interface RecoveryVerificationMapper {
    record JobRow(
            UUID requestId,
            UUID taskId,
            String service,
            String action,
            int attempts,
            Instant dispatchedAt,
            String receipt,
            UUID lockToken) {}

    record Row(
            UUID requestId,
            int version,
            UUID taskId,
            String ruleKey,
            Instant windowStart,
            Instant windowEnd,
            String verdict,
            String reason,
            String observations,
            Instant checkedAt,
            boolean terminal) {}

    int scheduleMissing(@Param("initialDelaySeconds") int initialDelaySeconds);

    /**
     * Fences a verdict against the claim that produced it. Returns null when the lease was lost;
     * the row lock serialises this check with every other state update on the job.
     */
    Integer lockClaim(@Param("requestId") UUID requestId, @Param("token") UUID token);

    List<JobRow> claimDue(
            @Param("limit") int limit,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("token") UUID token);

    /** Inserts the next append-only version and returns it for the outbox payload. */
    int append(
            @Param("requestId") UUID requestId,
            @Param("taskId") UUID taskId,
            @Param("ruleKey") String ruleKey,
            @Param("windowStart") Instant windowStart,
            @Param("windowEnd") Instant windowEnd,
            @Param("verdict") String verdict,
            @Param("reason") String reason,
            @Param("observations") String observations);

    int finish(
            @Param("requestId") UUID requestId,
            @Param("token") UUID token,
            @Param("verdict") String verdict,
            @Param("intervalSeconds") int intervalSeconds,
            @Param("terminal") boolean terminal);

    int release(@Param("requestId") UUID requestId, @Param("token") UUID token);

    List<Row> history(@Param("task") UUID task, @Param("request") UUID request);
}
