package io.rcagent.task;

import org.apache.ibatis.annotations.*;

import java.util.*;

/** Persistence adapter only; controllers consume TaskService DTOs, never this mapper. */
@Mapper
public interface TaskMapper {
    Optional<UUID> completedRun(@Param("id") UUID id);

    Optional<MyBatisTaskStore.ManualReceipt> findManual(@Param("actor") String actor, @Param("requestId") String requestId);
    int insertManual(@Param("input") TaskInputSnapshot input, @Param("requestId") String requestId, @Param("digest") String digest, @Param("queueSeconds") int queueSeconds);

    int insertMany(@Param("tasks") List<TaskInputSnapshot> tasks,@Param("queueSeconds") int queueSeconds);
    boolean lockAdmission();
    boolean lockClaim();
    int countOpen(@Param("source") String source);
    int expireQueued();
    int activeRuns();

    List<TaskView> lockMany(@Param("ids") Set<UUID> ids);

    Optional<TaskView> find(@Param("id") UUID id);

    List<TaskView> list(@Param("before") UUID before, @Param("limit") int limit);

    Optional<String> status(@Param("id") UUID id);

    Optional<UUID> claimNext(
            @Param("token") UUID token,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("maxAttempts") int maxAttempts);

    List<RunIdentity> claimBatch(
            @Param("limit") int limit,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("maxAttempts") int maxAttempts);

    int heartbeat(
            @Param("id") UUID id,
            @Param("token") UUID token,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("timeoutSeconds") int timeoutSeconds);

    Optional<UUID> lockExecution(@Param("id") UUID id, @Param("token") UUID token);

    int finish(
            @Param("id") UUID id,
            @Param("token") UUID token,
            @Param("status") String status,
            @Param("failure") String failure,
            @Param("timeoutSeconds") int timeoutSeconds);

    List<UUID> renewActive(
            @Param("tokens") Set<UUID> tokens,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("timeoutSeconds") int timeoutSeconds);

    int cancel(@Param("id") UUID id);

    int recover(@Param("maxAttempts") int maxAttempts, @Param("timeoutSeconds") int timeoutSeconds);
}
