package io.rcagent.remediation;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface RemediationMapper {
    record Row(
            UUID id,
            UUID taskId,
            UUID runId,
            String action,
            String target,
            UUID sourceEpoch,
            long expectedRevision,
            String state,
            String actor,
            Instant confirmedAt,
            Instant completedAt,
            String receipt,
            String failure) {}

    boolean reportExists(@Param("task") UUID task, @Param("run") UUID run);

    Optional<Row> find(@Param("task") UUID task, @Param("id") UUID id);

    List<Row> list(@Param("task") UUID task);

    int insert(
            @Param("task") UUID task,
            @Param("input") RemediationService.Confirmation input,
            @Param("actor") String actor);

    int finish(
            @Param("task") UUID task,
            @Param("id") UUID id,
            @Param("state") String state,
            @Param("receipt") String receipt,
            @Param("failure") String failure);
}
