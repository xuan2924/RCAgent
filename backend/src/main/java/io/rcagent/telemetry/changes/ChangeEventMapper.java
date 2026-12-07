package io.rcagent.telemetry.changes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChangeEventMapper {
    record Row(UUID id, String service, String environment, String changeType, String title, String summary,
               String versionBefore, String versionAfter, String actor, String source, Instant occurredAt, String metadata) {}

    int insert(@Param("id") UUID id, @Param("service") String service, @Param("environment") String environment,
               @Param("changeType") String changeType, @Param("title") String title, @Param("summary") String summary,
               @Param("versionBefore") String versionBefore, @Param("versionAfter") String versionAfter,
               @Param("actor") String actor, @Param("source") String source, @Param("occurredAt") Instant occurredAt,
               @Param("metadata") String metadata);

    List<Row> query(@Param("service") String service, @Param("start") Instant start, @Param("end") Instant end,
                    @Param("type") String type, @Param("limit") int limit, @Param("offset") int offset);
}
