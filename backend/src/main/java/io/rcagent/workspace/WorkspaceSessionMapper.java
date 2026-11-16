package io.rcagent.workspace;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WorkspaceSessionMapper {
    record Material(String path,String contentBase64,int byteLength,String actor,Instant createdAt) {}
    record Session(UUID runId,UUID taskId,String state,String anchorName,String anchorId,String materialsVolume,String artifactsVolume,Instant createdAt,Instant expiresAt) {}
    List<Material> materials(@Param("task") UUID task);
    int addMaterial(@Param("task") UUID task,@Param("path") String path,@Param("base64") String base64,@Param("bytes") int bytes,@Param("actor") String actor);
    boolean hasSession(@Param("task") UUID task);
    int reserve(@Param("task") UUID task,@Param("run") UUID run,@Param("anchor") String anchor,@Param("materials") String materials,@Param("artifacts") String artifacts);
    Optional<Session> find(@Param("task") UUID task,@Param("run") UUID run);
    int anchor(@Param("run") UUID run,@Param("id") String id);
    int state(@Param("run") UUID run,@Param("state") String state);
    List<Session> expired();
    List<Session> list(@Param("task") UUID task);
}
