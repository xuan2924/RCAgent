package io.rcagent.agent.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Human accuracy feedback, always bound to a published report run. */
@Mapper
public interface ReportFeedbackMapper {
    record Row(
            UUID id,
            UUID runId,
            UUID taskId,
            boolean accurate,
            String actualRootCause,
            String note,
            String submittedBy,
            Instant submittedAt,
            Instant updatedAt) {}

    record SummaryRow(long total, long accurate) {}

    record ServiceAccuracyRow(String service, long total, long accurate) {}

    record ErrorSampleRow(
            String actualRootCause,
            long occurrences,
            String latestNote,
            UUID latestTaskId,
            Instant latestSubmittedAt) {}

    /**
     * Insert or overwrite the one row per (published run, submitter). Returns empty when the task's
     * completed run has no published report, so publication is checked in the same statement.
     */
    Optional<Row> upsert(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("accurate") boolean accurate,
            @Param("actualRootCause") String actualRootCause,
            @Param("note") String note,
            @Param("submittedBy") String submittedBy);

    List<Row> publishedFeedback(@Param("task") UUID task);

    SummaryRow summary(
            @Param("since") Instant since,
            @Param("until") Instant until,
            @Param("service") String service);

    List<ServiceAccuracyRow> serviceAccuracy(
            @Param("since") Instant since,
            @Param("until") Instant until,
            @Param("service") String service);

    List<ErrorSampleRow> errorSamples(
            @Param("since") Instant since,
            @Param("until") Instant until,
            @Param("service") String service,
            @Param("limit") int limit);
}
