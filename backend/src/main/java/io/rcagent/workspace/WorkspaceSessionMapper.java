package io.rcagent.workspace;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface WorkspaceSessionMapper {
    record Material(
            String path, String contentBase64, int byteLength, String actor, Instant createdAt) {}

    record Session(
            UUID runId,
            UUID taskId,
            String state,
            String anchorName,
            String anchorId,
            String materialsVolume,
            String artifactsVolume,
            Instant createdAt,
            Instant expiresAt) {}

    List<Material> materials(@Param("task") UUID task);

    int addMaterial(
            @Param("task") UUID task,
            @Param("path") String path,
            @Param("base64") String base64,
            @Param("bytes") int bytes,
            @Param("actor") String actor);

    boolean hasSession(@Param("task") UUID task);

    int reserve(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("anchor") String anchor,
            @Param("materials") String materials,
            @Param("artifacts") String artifacts);

    Optional<Session> find(@Param("task") UUID task, @Param("run") UUID run);

    int anchor(@Param("run") UUID run, @Param("id") String id);

    int state(@Param("run") UUID run, @Param("state") String state);

    List<Session> expired();

    record Owner(UUID id, String status, UUID leaseToken, Instant leaseUntil, Instant now) {}

    List<Owner> owners(@Param("tasks") Set<UUID> tasks);

    int checked(@Param("runs") Set<UUID> runs);

    List<Session> list(@Param("task") UUID task);
}
