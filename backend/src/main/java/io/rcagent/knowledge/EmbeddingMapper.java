package io.rcagent.knowledge;

import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface EmbeddingMapper {
    record Job(UUID entryId, long entryVersion, long configurationVersion, String title, String content, String source) {}
    record Scored(UUID entryId, long entryVersion, double score) {}
    int lockConfiguration();
    EmbeddingSettings settings();
    int configure(@Param("settings") EmbeddingSettings settings, @Param("actor") String actor);
    void invalidateAll(@Param("version") long version);
    void carryForwardVectors(@Param("fromVersion") long fromVersion, @Param("toVersion") long toVersion);
    void audit(@Param("version") long version, @Param("action") String action, @Param("actor") String actor);
    long totalEntries();
    long readyEntries(@Param("version") long version);
    void publish(@Param("job") Job job, @Param("vector") String vector);
    List<Scored> nearest(@Param("version") long version, @Param("vector") String vector,
                         @Param("minimum") double minimum, @Param("limit") int limit);
}
