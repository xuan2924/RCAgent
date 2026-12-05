package io.rcagent.agent.store;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Agent event writes and the ordered pages used by history and SSE replay. */
@Mapper
public interface AgentEventMapper {
    record Event(long id, UUID runId, String type, String summary, Instant createdAt, UUID invocationId, long xid) {}

    int event(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("type") String type,
            @Param("summary") String summary,
            @Param("timeout") int timeout);

    int toolEvent(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("type") String type,
            @Param("summary") String summary,
            @Param("invocation") UUID invocation,
            @Param("timeout") int timeout);

    /** Legacy id-ordered page (REST history). Not a safe push cursor: ids can commit out of order. */
    List<Event> eventsById(@Param("task") UUID task, @Param("after") long after);

    Optional<Long> xidOf(@Param("task") UUID task, @Param("id") long id);

    /** (xid, id) cursor page, limited to xid below the snapshot xmin so the returned prefix can no longer change. */
    List<Event> events(@Param("task") UUID task, @Param("xid") long xid, @Param("id") long id);
}
