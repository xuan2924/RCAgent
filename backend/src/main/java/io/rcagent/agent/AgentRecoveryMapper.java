package io.rcagent.agent;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Safe query checkpoints and their adoption by a recovering run. */
@Mapper
public interface AgentRecoveryMapper {
    record QueryCheckpoint(UUID evidenceId, String payload) {}

    record Recovery(
            int attempts,
            UUID resumeFrom,
            UUID checkpointUsed,
            boolean replaySafe,
            String status,
            String failure) {}

    List<QueryCheckpoint> checkpoints(@Param("task") UUID task, @Param("run") UUID run);

    int checkpoint(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("payload") String payload);

    int restoreCheckpoints(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("entries") List<AgentEvidenceMapper.Restored> entries);

    Optional<UUID> resumeFrom(@Param("task") UUID task);

    int adopted(@Param("task") UUID task, @Param("run") UUID run, @Param("source") UUID source);

    Optional<Recovery> recovery(@Param("task") UUID task);
}
