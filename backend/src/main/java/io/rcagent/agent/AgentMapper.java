package io.rcagent.agent;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface AgentMapper {
    record Event(long id, UUID runId, String type, String summary, Instant createdAt, UUID invocationId, long xid) {}

    record Evidence(
            UUID id,
            UUID runId,
            String source,
            String content,
            boolean hasObservations,
            Instant createdAt, UUID invocationId, String scopeJson) {}

    Optional<UUID> active(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("timeout") int timeout,
            @Param("lock") boolean lock);

    int event(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("type") String type,
            @Param("summary") String summary);

    int toolEvent(UUID task,UUID run,String type,String summary,UUID invocation);

    int evidence(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("source") String source,
            @Param("content") String content,
            @Param("observed") boolean observed,@Param("invocation") UUID invocation,@Param("scope") String scope);

    int report(@Param("task") UUID task, @Param("run") UUID run, @Param("content") String content);

    /** Legacy id-ordered page (REST history). Not a safe push cursor: ids can commit out of order. */
    List<Event> eventsById(@Param("task") UUID task, @Param("after") long after);

    default List<Event> events(UUID task, long after) {
        return eventsById(task, after);
    }

    /** (xid, id) cursor page, limited to xid below the snapshot xmin so the returned prefix can no longer change. */
    List<Event> events(@Param("task") UUID task, @Param("xid") long xid, @Param("id") long id);

    List<Evidence> evidenceList(@Param("task") UUID task, @Param("run") UUID run);

    record PublishedReport(UUID runId, String content) {}

    default Optional<PublishedReport> finalReport(UUID task) {
        return completedRun(task).flatMap(run -> reportForRun(task, run));
    }

    Optional<UUID> completedRun(@Param("task") UUID task);

    Optional<PublishedReport> reportForRun(@Param("task") UUID task, @Param("run") UUID run);

    record QueryCheckpoint(UUID evidenceId, String payload) {}

    record Restored(UUID id, DiagnosticTools.Result result, String payload,UUID sourceId) {}

    int restoreEvidence(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("entries") List<Restored> entries);

    int restoreCheckpoints(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("entries") List<Restored> entries);

    record Recovery(
            int attempts,
            UUID resumeFrom,
            UUID checkpointUsed,
            boolean replaySafe,
            String status,
            String failure) {}

    List<QueryCheckpoint> checkpoints(@Param("task") UUID task, @Param("run") UUID run);

    int checkpoint(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("payload") String payload);

    Optional<UUID> resumeFrom(@Param("task") UUID task);

    int adopted(@Param("task") UUID task, @Param("run") UUID run, @Param("source") UUID source);

    Optional<Recovery> recovery(@Param("task") UUID task);

    Optional<String> configuration();

    int configure(@Param("content") String content);
}
