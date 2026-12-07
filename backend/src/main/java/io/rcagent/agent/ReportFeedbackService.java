package io.rcagent.agent;

import io.rcagent.agent.store.ReportFeedbackMapper;
import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Human accuracy feedback on a published report. Duplicate submissions by the same principal
 * overwrite the single (run, submitter) row; the report content itself is never modified.
 */
@Service
public class ReportFeedbackService {
    public record ReportFeedbackView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID runId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID taskId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean accurate,
            @Schema(nullable = true) String actualRootCause,
            @Schema(nullable = true) String note,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String submittedBy,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant submittedAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt) {
        static ReportFeedbackView of(ReportFeedbackMapper.Row row) {
            return new ReportFeedbackView(
                    row.id(),
                    row.runId(),
                    row.taskId(),
                    row.accurate(),
                    row.actualRootCause(),
                    row.note(),
                    row.submittedBy(),
                    row.submittedAt(),
                    row.updatedAt());
        }
    }

    /** Per-service accuracy distribution; the ratio is 0 when the service has no feedback. */
    public record ServiceAccuracyView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long accurate,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inaccurate,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double accurateRatio) {
        static ServiceAccuracyView of(ReportFeedbackMapper.ServiceAccuracyRow row) {
            return new ServiceAccuracyView(
                    row.service(),
                    row.total(),
                    row.accurate(),
                    row.total() - row.accurate(),
                    ratio(row.accurate(), row.total()));
        }
    }

    /** A recurring human correction, ordered by frequency so it can become a runbook/test case. */
    public record ErrorSampleView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actualRootCause,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long occurrences,
            @Schema(nullable = true) String latestNote,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID latestTaskId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant latestSubmittedAt) {
        static ErrorSampleView of(ReportFeedbackMapper.ErrorSampleRow row) {
            return new ErrorSampleView(
                    row.actualRootCause(),
                    row.occurrences(),
                    row.latestNote(),
                    row.latestTaskId(),
                    row.latestSubmittedAt());
        }
    }

    /**
     * Read-only aggregate over published-run feedback. The window is inclusive on both ends and
     * bounds submission time; null filters mean "all". Callers cannot mutate feedback here.
     */
    public record FeedbackSummaryView(
            @Schema(nullable = true) Instant since,
            @Schema(nullable = true) Instant until,
            @Schema(nullable = true) String service,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long accurate,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inaccurate,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double accurateRatio,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                    List<ServiceAccuracyView> services,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
                    List<ErrorSampleView> topErrors) {}

    private static final int MAX_ERROR_SAMPLES = 10;

    private final ReportFeedbackMapper mapper;

    public ReportFeedbackService(ReportFeedbackMapper mapper) {
        this.mapper = mapper;
    }

    public ReportFeedbackView submit(
            UUID task, String submitter, boolean accurate, String actualRootCause, String note) {
        return mapper.upsert(UUID.randomUUID(), task, accurate, actualRootCause, note, submitter)
                .map(ReportFeedbackView::of)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "REPORT_NOT_PUBLISHED",
                                        "报告尚未发布，无法提交反馈",
                                        HttpStatus.CONFLICT));
    }

    public List<ReportFeedbackView> list(UUID task) {
        return mapper.publishedFeedback(task).stream()
                .map(ReportFeedbackView::of)
                .toList();
    }

    public FeedbackSummaryView summary(Instant since, Instant until, String service) {
        if (since != null && until != null && !since.isBefore(until)) {
            throw new BusinessException(
                    "FEEDBACK_SUMMARY_WINDOW_INVALID",
                    "统计时间窗起点必须早于终点",
                    HttpStatus.BAD_REQUEST);
        }
        String filter = service == null || service.isBlank() ? null : service;
        ReportFeedbackMapper.SummaryRow total = mapper.summary(since, until, filter);
        long count = total == null ? 0 : total.total();
        long accurate = total == null ? 0 : total.accurate();
        return new FeedbackSummaryView(
                since,
                until,
                filter,
                count,
                accurate,
                count - accurate,
                ratio(accurate, count),
                mapper.serviceAccuracy(since, until, filter).stream()
                        .map(ServiceAccuracyView::of)
                        .toList(),
                mapper.errorSamples(since, until, filter, MAX_ERROR_SAMPLES).stream()
                        .map(ErrorSampleView::of)
                        .toList());
    }

    private static double ratio(long accurate, long total) {
        return total == 0 ? 0.0 : (double) accurate / total;
    }
}
