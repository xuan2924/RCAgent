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

    record ChunkRow(UUID id, UUID entryId, long entryVersion, int chunkIndex, String headingPath,
                    String content, String title, String source, UUID reportTask, UUID reportRun) {}

    List<Row> listEntries(@Param("query") String query, @Param("offset") int offset, @Param("limit") int limit);
    List<ChunkRow> lexicalChunks(@Param("patterns") List<String> patterns);
    List<ChunkRow> findChunks(@Param("ids") List<UUID> ids);
    Optional<ChunkRow> lockChunk(@Param("id") UUID id);
    List<Row> findAll(@Param("ids") List<UUID> ids);
    Optional<Row> lockEntry(@Param("id") UUID id);
    Optional<Row> find(@Param("id") UUID id);
    int insert(@Param("id") UUID id, @Param("title") String title, @Param("content") String content, @Param("source") String source,
               @Param("task") UUID task, @Param("run") UUID run, @Param("actor") String actor);
    int update(@Param("id") UUID id, @Param("version") long version, @Param("title") String title,
               @Param("content") String content, @Param("source") String source, @Param("actor") String actor);
    int delete(@Param("id") UUID id, @Param("version") long version);
    void audit(@Param("id") UUID id, @Param("version") long version, @Param("action") String action, @Param("actor") String actor, @Param("source") String source);
    void deleteChunks(@Param("entryId") UUID entryId);
    void insertChunk(@Param("id") UUID id, @Param("entryId") UUID entryId, @Param("entryVersion") long entryVersion,
                     @Param("chunkIndex") int chunkIndex, @Param("headingPath") String headingPath,
                     @Param("content") String content, @Param("charCount") int charCount);
}
