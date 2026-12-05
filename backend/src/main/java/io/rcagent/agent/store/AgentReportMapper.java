package io.rcagent.agent.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;
import java.util.UUID;

/** Report drafts and the published report bound to the completed run. */
@Mapper
public interface AgentReportMapper {
    int report(
            @Param("task") UUID task,
            @Param("run") UUID run,
            @Param("content") String content,
            @Param("timeout") int timeout);

    record PublishedReport(UUID runId, String content) {}

    default Optional<PublishedReport> finalReport(UUID task) {
        return completedRun(task).flatMap(run -> reportForRun(task, run));
    }

    Optional<UUID> completedRun(@Param("task") UUID task);

    Optional<PublishedReport> reportForRun(@Param("task") UUID task, @Param("run") UUID run);
}
