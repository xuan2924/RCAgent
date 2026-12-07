package io.rcagent.remediation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Conditional state transitions for the durable two-person approval ledger. */
@Mapper
public interface RemediationRequestMapper {
    record Row(
            UUID id,
            UUID taskId,
            UUID runId,
            String action,
            String parameters,
            String fingerprint,
            String state,
            long version,
            String requestedBy,
            Instant requestedAt,
            String decidedBy,
            Instant decidedAt,
            Instant deadlineAt,
            Instant consumedAt,
            String receipt,
            String failure) {}

    /** Minimal identity for recording the outbound audit event of a swept row. */
    record SweptRow(UUID id, UUID taskId) {}

    Optional<UUID> publishedRun(@Param("task") UUID task);

    Optional<Row> find(@Param("task") UUID task, @Param("id") UUID id);

    List<Row> list(@Param("task") UUID task);

    int insert(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("action") String action,
            @Param("parameters") String parameters,
            @Param("fingerprint") String fingerprint,
            @Param("actor") String actor,
            @Param("ttlSeconds") int ttlSeconds);

    int decide(
            @Param("task") UUID task,
            @Param("id") UUID id,
            @Param("state") String state,
            @Param("actor") String actor,
            @Param("fingerprint") String fingerprint);

    int expireOverdue(@Param("task") UUID task, @Param("id") UUID id);

    /** Advances a bounded batch of overdue PENDING/APPROVED rows to EXPIRED. */
    List<SweptRow> expireOverdueBatch(@Param("limit") int limit);

    /** Advances consumed rows that overran the dispatch timeout to UNCERTAIN for manual review. */
    List<SweptRow> markStaleConsumed(
            @Param("timeoutSeconds") int timeoutSeconds, @Param("limit") int limit);

    int consume(
            @Param("task") UUID task,
            @Param("id") UUID id,
            @Param("fingerprint") String fingerprint);

    int complete(
            @Param("task") UUID task,
            @Param("id") UUID id,
            @Param("version") long version,
            @Param("state") String state,
            @Param("receipt") String receipt,
            @Param("failure") String failure);
}
