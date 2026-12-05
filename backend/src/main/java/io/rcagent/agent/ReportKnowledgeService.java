package io.rcagent.agent;

import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.knowledge.KnowledgeEntry;
import io.rcagent.knowledge.KnowledgeService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Imports the published report of a completed run into editable knowledge. */
@Service
public class ReportKnowledgeService {
    @Schema(name = "KnowledgeReportImport")
    public record ReportImport(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID runId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}

    private final AgentReportMapper reports;
    private final KnowledgeService knowledge;

    public ReportKnowledgeService(AgentReportMapper reports, KnowledgeService knowledge) {
        this.reports = reports;
        this.knowledge = knowledge;
    }

    @Transactional
    public KnowledgeEntry importReport(UUID task, ReportImport input, String actor) {
        KnowledgeService.requireConfirmation(input.confirmed());
        var report = reports.finalReport(task)
                .orElseThrow(() -> new BusinessException("REPORT_NOT_PUBLISHED", "没有已发布报告可入库", HttpStatus.CONFLICT));
        if (!report.runId().equals(input.runId()))
            throw new BusinessException("REPORT_RUN_CHANGED", "请重新核对要入库的报告运行", HttpStatus.CONFLICT);
        return knowledge.importReport(task, report.runId(), input.title(), report.content(), input.confirmed(), actor);
    }
}
