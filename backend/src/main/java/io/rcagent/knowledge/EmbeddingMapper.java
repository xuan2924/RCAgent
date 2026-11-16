package io.rcagent.knowledge;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmbeddingMapper {
    record Counts(long pending, long indexing, long ready, long failed) { public long total() { return pending + indexing + ready + failed; } }
    record Job(UUID entryId, long entryVersion, long configurationVersion, String title, String content, String source) {}
    record Scored(UUID id, String title, String content, String source, long version, UUID reportTask, UUID reportRun,
                  String createdBy, String updatedBy, Instant createdAt, Instant updatedAt, double score) {
        KnowledgeEntry view() { return new KnowledgeEntry(id,title,content,source,version,reportTask,reportRun,createdBy,updatedBy,createdAt,updatedAt); }
    }
    record Request(UUID requestId,long version,String state,UUID entryId,boolean expired) {}
    int lockConfiguration();
    Optional<Request> request(@Param("requestId") UUID requestId);
    Optional<Request> activeRequest();
    boolean hasIndexing();
    long requestCount();
    void insertRequest(@Param("requestId") UUID requestId,@Param("version") long version);
    int finishRequest(@Param("requestId") UUID requestId,@Param("state") String state,@Param("entryId") UUID entryId);
    int recoverRequests();
    EmbeddingSettings settings();
    int configure(@Param("settings") EmbeddingSettings settings, @Param("actor") String actor);
    void invalidateAll(@Param("version") long version);
    void audit(@Param("version") long version, @Param("action") String action, @Param("actor") String actor);
    Counts counts(@Param("version") long version);
    Optional<Job> claim(@Param("version") long version, @Param("token") UUID token);
    int complete(@Param("job") Job job, @Param("token") UUID token, @Param("vector") String vector);
    int fail(@Param("job") Job job, @Param("token") UUID token);
    int retry(@Param("version") long version);
    List<Scored> nearest(@Param("version") long version, @Param("vector") String vector,
                         @Param("minimum") double minimum, @Param("limit") int limit);
}
