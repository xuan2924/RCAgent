package io.rcagent.alert;

import org.apache.ibatis.annotations.*;

import java.util.*;

@Mapper
public interface AlertReadMapper {
    record TaskState(UUID id, String status) {}

    List<TaskState> taskStates(@Param("ids") Set<UUID> ids);

    List<AlertView> list(
            @Param("service") String service,
            @Param("status") String status,
            @Param("before") String before,
            @Param("limit") int limit);

    Optional<AlertView> find(@Param("id") String id);

    Optional<String> labels(@Param("id") String id);

    List<AlertRows.Event> events(
            @Param("id") String id, @Param("before") String before, @Param("limit") int limit);

    boolean eventCursorExists(@Param("id") String id, @Param("before") String before);
}
