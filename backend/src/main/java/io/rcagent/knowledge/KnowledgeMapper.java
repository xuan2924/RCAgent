package io.rcagent.knowledge;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface KnowledgeMapper {
    record Row(UUID id, String title, String content, String source, long version, UUID reportTask, UUID reportRun,
               String createdBy, String updatedBy, Instant createdAt, Instant updatedAt) {
        KnowledgeEntry view() { return new KnowledgeEntry(id, title, content, source, version, reportTask, reportRun, createdBy, updatedBy, createdAt, updatedAt); }
    }
    List<Row> pendingBatch(@Param("version") long version, @Param("limit") int limit);
    List<Row> listEntries(@Param("query") String query, @Param("offset") int offset, @Param("limit") int limit);
    List<Row> lexicalCandidates(@Param("patterns") List<String> patterns);
    List<Row> findAll(@Param("ids") List<UUID> ids);
    Optional<Row> lockEntry(@Param("id") UUID id);
    Optional<Row> find(@Param("id") UUID id);
    int insert(@Param("id") UUID id, @Param("title") String title, @Param("content") String content, @Param("source") String source,
               @Param("task") UUID task, @Param("run") UUID run, @Param("actor") String actor);
    int update(@Param("id") UUID id, @Param("version") long version, @Param("title") String title,
               @Param("content") String content, @Param("source") String source, @Param("actor") String actor);
    int delete(@Param("id") UUID id, @Param("version") long version);
    void audit(@Param("id") UUID id, @Param("version") long version, @Param("action") String action, @Param("actor") String actor, @Param("source") String source);
}
