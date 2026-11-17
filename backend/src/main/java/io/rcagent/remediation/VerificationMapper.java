package io.rcagent.remediation;

import org.apache.ibatis.annotations.*;

import java.time.Instant;
import java.util.*;

@Mapper
public interface VerificationMapper {
    record Row(
            UUID actionId,
            UUID taskId,
            UUID sourceEpoch,
            long revision,
            Instant windowStart,
            Instant windowEnd,
            Instant evaluateAfter,
            String criteria,
            String state,
            String verdict,
            String reason,
            String observations,
            Instant checkedAt) {}

    List<RemediationMapper.Row> unregistered(@Param("after") UUID after);

    Set<UUID> registered(@Param("ids") List<UUID> ids);

    Optional<Row> claimRecheck(
            @Param("task") UUID task, @Param("action") UUID action, @Param("token") UUID token);

    int insert(
            @Param("action") UUID action,
            @Param("task") UUID task,
            @Param("epoch") UUID epoch,
            @Param("revision") long revision,
            @Param("start") Instant start,
            @Param("end") Instant end,
            @Param("after") Instant after,
            @Param("criteria") String criteria);

    List<Row> claim(@Param("token") UUID token);

    int finish(
            @Param("action") UUID action,
            @Param("token") UUID token,
            @Param("verdict") String verdict,
            @Param("reason") String reason,
            @Param("observations") String observations);

    int expire();

    List<Row> list(@Param("task") UUID task);
}
