package io.rcagent.agent.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Evidence saved per run; a retry starts a fresh run and never copies prior query results. */
@Mapper
public interface AgentEvidenceMapper {
    record Evidence(
            UUID id,
            UUID runId,
            String source,
            String content,
            boolean hasObservations,
            Instant createdAt, UUID invocationId, String scopeJson) {}

    int evidence(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("source") String source,
            @Param("content") String content,
            @Param("observed") boolean observed,@Param("invocation") UUID invocation,@Param("scope") String scope,
            @Param("timeout") int timeout);

    List<Evidence> evidenceList(@Param("task") UUID task, @Param("run") UUID run);
}
