package io.rcagent.knowledge;

import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmbeddingMapper {
    record ChunkJob(UUID id, UUID entryId, long entryVersion, int chunkIndex, String headingPath,
                    String content) {}
    record Scored(UUID chunkId, UUID entryId, long entryVersion, int chunkIndex, String headingPath,
                  String content, double score) {}

    int lockConfiguration();
    EmbeddingSettings settings();
    int configure(@Param("settings") EmbeddingSettings settings, @Param("actor") String actor);
    void carryForwardVectors(@Param("fromVersion") long fromVersion, @Param("toVersion") long toVersion);
    void audit(@Param("version") long version, @Param("action") String action, @Param("actor") String actor);

    /** Claims a short lease on pending chunks; another node's live lease is skipped, not waited on. */
    List<ChunkJob> claimPending(@Param("version") long version, @Param("limit") int limit,
                                @Param("worker") UUID worker, @Param("leaseSeconds") int leaseSeconds);
    int publish(@Param("job") ChunkJob job, @Param("version") long configurationVersion,
                @Param("dimensions") int dimensions, @Param("vector") String vector);
    void clearClaim(@Param("chunkId") UUID chunkId);
    void recordFailure(@Param("chunkId") UUID chunkId, @Param("error") String error,
                       @Param("maxAttempts") int maxAttempts, @Param("retrySeconds") int retrySeconds);
    void resetFailed();
    long totalChunks();
    long readyChunks(@Param("version") long version);
    int deleteOlderVersions(@Param("version") long version);

    List<Scored> nearest1024(@Param("version") long version, @Param("vector") String vector,
                             @Param("minimum") double minimum, @Param("limit") int limit);
    List<Scored> nearest1536(@Param("version") long version, @Param("vector") String vector,
                             @Param("minimum") double minimum, @Param("limit") int limit);
}
