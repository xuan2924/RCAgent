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
}
