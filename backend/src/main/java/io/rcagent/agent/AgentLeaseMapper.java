package io.rcagent.agent;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;
import java.util.UUID;

/** Lease fencing check shared by every agent mutation. */
@Mapper
public interface AgentLeaseMapper {
    Optional<UUID> active(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("timeout") int timeout,
            @Param("lock") boolean lock);
}
