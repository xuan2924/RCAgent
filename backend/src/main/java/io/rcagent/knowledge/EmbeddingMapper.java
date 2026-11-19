package io.rcagent.knowledge;

import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmbeddingMapper {
    record Counts(long pending, long indexing, long ready, long failed) {
        public long total() { return pending + indexing + ready + failed; }
    }
    record Job(UUID entryId, long entryVersion, long configurationVersion, String title, String content, String source) {}
    record Scored(UUID entryId, long entryVersion, double score) {}
    record Request(UUID requestId, long version, String state, UUID entryId, Long entryVersion, boolean expired) {}
    int lockConfiguration();
    Optional<Request> request(@Param("requestId") UUID requestId);
    Optional<Request> lockRequest(@Param("requestId") UUID requestId);
    Optional<Request> activeRequest();
    void insertRequest(@Param("requestId") UUID requestId, @Param("version") long version,
                       @Param("job") Job job, @Param("actor") String actor);
    int finishRequest(@Param("requestId") UUID requestId, @Param("state") String state, @Param("error") String error);
    int recoverRequests();
    int releaseFailed(long version);
    EmbeddingSettings settings();
    int configure(@Param("settings") EmbeddingSettings settings, @Param("actor") String actor);
    void invalidateAll(@Param("version") long version);
    void carryForwardVectors(@Param("fromVersion") long fromVersion, @Param("toVersion") long toVersion);
    void audit(@Param("version") long version, @Param("action") String action, @Param("actor") String actor);
    List<Scored> published(@Param("version") long version);
    void publish(@Param("job") Job job, @Param("vector") String vector);
    List<Scored> nearest(@Param("version") long version, @Param("dimensions") int dimensions,
                         @Param("vector") String vector, @Param("minimum") double minimum, @Param("limit") int limit);
}
