package io.rcagent.agent;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AgentMapper {
    record Event(long id, UUID runId, String type, String summary, Instant createdAt) {}
    record Evidence(UUID id, UUID runId, String source, String content, boolean hasObservations, Instant createdAt) {}
    Optional<UUID> active(@Param("task") UUID task, @Param("run") UUID run,
                         @Param("timeout") int timeout, @Param("lock") boolean lock);
    int event(@Param("task") UUID task, @Param("run") UUID run, @Param("type") String type, @Param("summary") String summary);
    int evidence(@Param("id") UUID id, @Param("task") UUID task, @Param("run") UUID run,
                 @Param("source") String source, @Param("content") String content, @Param("observed") boolean observed);
    int report(@Param("task") UUID task, @Param("run") UUID run, @Param("content") String content);
    List<Event> events(@Param("task") UUID task, @Param("after") long after);
    List<Evidence> evidenceList(@Param("task") UUID task, @Param("run") UUID run);
    record PublishedReport(UUID runId, String content) {}
    Optional<PublishedReport> finalReport(@Param("task") UUID task);
    Optional<String> configuration();
    int configure(@Param("content") String content);
}
