package io.rcagent.agent;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface ChildMapper {
    record Row(
            UUID id,
            UUID runId,
            String role,
            String goal,
            String status,
            String report,
            String failure,
            Instant createdAt,
            Instant completedAt) {}

    int begin(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("role") String role,
            @Param("goal") String goal);

    int finish(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("child") UUID child,
            @Param("report") String report,
            @Param("failure") String failure);

    Optional<UUID> activeRun(@Param("task") UUID task, @Param("timeout") int timeout);

    List<Row> list(@Param("task") UUID task, @Param("timeout") int timeout);
}
