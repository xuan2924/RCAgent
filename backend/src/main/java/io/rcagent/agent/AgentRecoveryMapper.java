package io.rcagent.agent;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;
import java.util.UUID;

/** Read-side attempt state; interrupted runs are retried as fresh runs, never resumed from old queries. */
@Mapper
public interface AgentRecoveryMapper {
    record Recovery(
            int attempts,
            boolean replaySafe,
            String status,
            String failure,
            int maxAttempts,
            int timeoutSeconds) {}

    Optional<Recovery> recovery(@Param("task") UUID task);
}
