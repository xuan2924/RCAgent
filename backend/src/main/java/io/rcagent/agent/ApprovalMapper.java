package io.rcagent.agent;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface ApprovalMapper {
    record Row(
            UUID id,
            UUID runId,
            String tool,
            String parameters,
            String fingerprint,
            ApprovalStore.State state,
            Instant requestedAt,
            Instant expiresAt,
            String decidedBy,
            Instant decidedAt,
            Instant consumedAt) {
        ApprovalStore.View view() {
            return new ApprovalStore.View(
                    id,
                    runId,
                    tool,
                    parameters,
                    fingerprint,
                    state,
                    requestedAt,
                    expiresAt,
                    decidedBy,
                    decidedAt,
                    consumedAt);
        }
    }

    int waiting(@Param("task") UUID task, @Param("run") UUID run, @Param("timeout") int timeout);

    int insert(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("tool") String tool,
            @Param("fingerprint") String fingerprint,
            @Param("parameters") String parameters,
            @Param("seconds") int seconds,
            @Param("timeout") int timeout);

    Optional<Row> find(@Param("task") UUID task, @Param("id") UUID id);

    List<Row> list(@Param("task") UUID task, @Param("timeout") int timeout);

    int expire(@Param("task") UUID task, @Param("id") UUID id);

    int decide(
            @Param("task") UUID task,
            @Param("id") UUID id,
            @Param("fingerprint") String fingerprint,
            @Param("approved") boolean approved,
            @Param("administrator") String administrator,
            @Param("timeout") int timeout);

    int consume(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("id") UUID id,
            @Param("fingerprint") String fingerprint,
            @Param("timeout") int timeout);

    int resume(@Param("task") UUID task, @Param("run") UUID run, @Param("timeout") int timeout);

    Optional<String> policy();

    void policyUpdate(@Param("content") String content);
}
