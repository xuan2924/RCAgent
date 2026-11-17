package io.rcagent.workspace;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface WorkspaceMapper {
    record Row(
            UUID id,
            UUID taskId,
            UUID runId,
            String kind,
            String path,
            String request,
            String state,
            String containerName,
            String containerId,
            String cleanupState,
            String result,
            Instant createdAt,
            Instant completedAt) {}

    int prepare(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("kind") String kind,
            @Param("path") String path,
            @Param("request") String request);

    int unsafe(@Param("task") UUID task, @Param("run") UUID run);

    int reserve(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("id") UUID id,
            @Param("name") String name);

    int beginCreate(@Param("id") UUID id);

    int cleanUnstarted(@Param("id") UUID id);

    int created(@Param("id") UUID id, @Param("container") String container);

    int cleanup(
            @Param("id") UUID id,
            @Param("container") String container,
            @Param("state") String state);

    int finish(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("result") String result,
            @Param("state") String state);

    int safe(@Param("task") UUID task, @Param("run") UUID run);

    Optional<Row> find(@Param("task") UUID task, @Param("id") UUID id);

    List<Row> list(@Param("task") UUID task);

    Optional<Row> pendingCleanup(@Param("task") UUID task, @Param("run") UUID run);
}
