package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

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
    private final ObjectMapper json;

    public ReportKnowledgeService(AgentReportMapper reports, KnowledgeService knowledge, ObjectMapper json) {
        this.reports = reports;
        this.knowledge = knowledge;
        this.json = json;
    }

    @Transactional
    public KnowledgeEntry importReport(UUID task, ReportImport input, String actor) {
        KnowledgeService.requireConfirmation(input.confirmed());
        var report = reports.finalReport(task)
                .orElseThrow(() -> new BusinessException("REPORT_NOT_PUBLISHED", "没有已发布报告可入库", HttpStatus.CONFLICT));
        if (!report.runId().equals(input.runId()))
            throw new BusinessException("REPORT_RUN_CHANGED", "请重新核对要入库的报告运行", HttpStatus.CONFLICT);
        DiagnosticReport parsed;
        try {
            parsed = json.readValue(report.content(), DiagnosticReport.class);
        } catch (JsonProcessingException invalid) {
            throw new BusinessException(
                    "REPORT_CONTENT_INVALID",
                    "已发布报告内容无法解析，未导入知识库",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }
        if (parsed == null)
            throw new BusinessException(
                    "REPORT_CONTENT_INVALID", "已发布报告内容为空", HttpStatus.UNPROCESSABLE_ENTITY);
        String markdown = ReportMarkdownRenderer.render(input.title(), parsed);
        return knowledge.importReport(task, report.runId(), input.title(), markdown, input.confirmed(), actor);
    }
}
