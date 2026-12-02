package io.rcagent.agent;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Evidence saved per run, plus copies made when a recoverable run adopts prior queries. */
@Mapper
public interface AgentEvidenceMapper {
    record Evidence(
            UUID id,
            UUID runId,
            String source,
            String content,
            boolean hasObservations,
            Instant createdAt, UUID invocationId, String scopeJson) {}

    record Restored(UUID id, DiagnosticTools.Result result, String payload,UUID sourceId) {}

    int evidence(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("source") String source,
            @Param("content") String content,
            @Param("observed") boolean observed,@Param("invocation") UUID invocation,@Param("scope") String scope);

    List<Evidence> evidenceList(@Param("task") UUID task, @Param("run") UUID run);

    int restoreEvidence(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("entries") List<Restored> entries);
}
