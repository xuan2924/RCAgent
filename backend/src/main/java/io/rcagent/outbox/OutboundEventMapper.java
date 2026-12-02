package io.rcagent.outbox;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Transactional-outbox persistence: enqueue in the business transaction, claim and settle apart. */
@Mapper
public interface OutboundEventMapper {
    record Claimed(
            UUID eventId,
            String aggregateType,
            String aggregateId,
            String eventType,
            String payload,
            int attempts,
            Instant createdAt,
            UUID lockToken) {}

    record Row(
            UUID eventId,
            String aggregateType,
            String aggregateId,
            String eventType,
            String payload,
            String state,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant createdAt,
            Instant deliveredAt) {}

    int insert(
            @Param("eventId") UUID eventId,
            @Param("aggregateType") String aggregateType,
            @Param("aggregateId") String aggregateId,
            @Param("eventType") String eventType,
            @Param("payload") String payload);

    int insertReportPublished(
            @Param("eventId") UUID eventId,
            @Param("task") UUID task,
            @Param("run") UUID run);

    List<Claimed> claimDue(
            @Param("limit") int limit,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("token") UUID token);

    int delivered(@Param("eventId") UUID eventId, @Param("token") UUID token);

    int failed(
            @Param("eventId") UUID eventId,
            @Param("token") UUID token,
            @Param("terminal") boolean terminal,
            @Param("delayMillis") long delayMillis,
            @Param("error") String error);

    int revive(@Param("eventId") UUID eventId);

    Optional<Row> find(@Param("eventId") UUID eventId);

    List<Row> dead(@Param("limit") int limit);
}
