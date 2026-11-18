package io.rcagent.alert;

import org.apache.ibatis.annotations.*;

import java.util.*;

@Mapper
public interface AlertMapper {
    record Context(String eventId, String source, long startsAtNanos, String name,
                   String currentStatus, String eventStatus, String summary, long upstreamTruncated) {}
    List<Context> taskContext(UUID task);

    String lockTimeout();

    Boolean lockGuard();

    List<AlertRows.Archive> archives(@Param("ids") Set<String> ids);

    List<AlertRows.Group> groups(@Param("ids") Set<String> ids);

    Set<String> knownEvents(@Param("ids") Set<String> ids);

    int upsertAlerts(@Param("rows") List<AlertRows.Archive> rows);

    int upsertGroups(@Param("rows") List<AlertRows.Group> rows);

    int upsertEvents(@Param("rows") List<AlertRows.Event> rows);

    int appendContexts(@Param("rows") List<AlertRows.Context> rows);
}
