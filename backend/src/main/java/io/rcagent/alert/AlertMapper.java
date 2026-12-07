package io.rcagent.alert;

import org.apache.ibatis.annotations.*;

import java.util.*;

@Mapper
public interface AlertMapper {
    /** {@code disposition} is TRIGGER for the frozen intake events and MERGED_IN_COOLDOWN for later storm matches. */
    record Context(String eventId, String alertId, String source, String startsAt, String receivedAt, String name,
                   String statusAtIntake, String summary, long upstreamTruncated, String disposition) {}
    List<Context> taskContext(UUID task);

    String lockTimeout();

    List<AlertRows.Archive> archives(@Param("ids") Set<String> ids);

    List<AlertRows.Group> groups(@Param("ids") Set<String> ids);

    Set<String> knownEvents(@Param("ids") Set<String> ids);

    int upsertAlerts(@Param("rows") List<AlertRows.Archive> rows);

    int upsertGroups(@Param("rows") List<AlertRows.Group> rows);

    /** Inserts missing group rows without a task so they can be locked; existing rows are left untouched. */
    int reserveGroups(@Param("rows") List<AlertRows.Group> rows);

    int upsertEvents(@Param("rows") List<AlertRows.Event> rows);

    int appendContexts(@Param("rows") List<AlertRows.Context> rows);

    int markNoTask(@Param("ids") Set<String> ids, @Param("reason") String reason);
}
