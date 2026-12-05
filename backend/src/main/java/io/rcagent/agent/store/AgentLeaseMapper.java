package io.rcagent.agent.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;
import java.util.UUID;

/** Read-only lease check used before external calls; writes carry their own single-statement fence. */
@Mapper
public interface AgentLeaseMapper {
    Optional<UUID> active(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("timeout") int timeout);

    /** Used after a zero-row ledger finish to distinguish a closed invocation from a lost lease. */
    Optional<UUID> activeForInvocation(
            @Param("id") UUID invocation,
            @Param("timeout") int timeout);
}
