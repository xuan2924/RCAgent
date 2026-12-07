package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.knowledge.KnowledgeMapper;
import io.rcagent.knowledge.KnowledgeService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportKnowledgeServiceTest {
    final AgentReportMapper reports = mock(AgentReportMapper.class);
    final KnowledgeMapper knowledgeMapper = mock(KnowledgeMapper.class);
    final KnowledgeService knowledge = new KnowledgeService(knowledgeMapper);
    final ObjectMapper json = new ObjectMapper();
    final ReportKnowledgeService service = new ReportKnowledgeService(reports, knowledge, json);
    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();

    private String publishedJson() throws Exception {
        UUID evidence = UUID.randomUUID();
        var report =
                new DiagnosticReport(
                        DiagnosticReport.Verdict.CANDIDATES,
                        "连接池等待超时导致订单接口失败",
                        List.of("orders"),
                        List.of(new DiagnosticReport.Hypothesis("HikariCP 连接池耗尽", List.of(evidence))),
                        List.of(new DiagnosticReport.Observation("等待时间持续升高", List.of(evidence))),
                        List.of("覆盖未知"),
                        List.of("相关不是因果"),
                        List.of(
                                new DiagnosticReport.Recommendation(
                                        "核对连接池配置",
                                        "低",
                                        "orders",
                                        List.of("检查最大连接数"),
                                        List.of("kubectl describe configmap pool"),
                                        List.of("只读权限"),
                                        "恢复上一版本配置")));
        return json.writeValueAsString(report);
    }

    @Test void importsThePublishedReportAsCleanChineseMarkdownWithoutEvidenceUuids() throws Exception {
        when(reports.finalReport(task))
                .thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, publishedJson())));
        when(knowledgeMapper.find(any())).thenAnswer(call -> Optional.of(new KnowledgeMapper.Row(
                call.getArgument(0), "report", "markdown", "diagnostic-report:" + task + ":" + run, 1,
                task, run, "admin", "admin", Instant.EPOCH, Instant.EPOCH)));

        service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, true), "admin");

        var content = ArgumentCaptor.forClass(String.class);
        verify(knowledgeMapper).insert(any(), eq("report"), content.capture(),
                eq("diagnostic-report:" + task + ":" + run), eq(task), eq(run), eq("admin"));
        assertThat(content.getValue())
                .contains("# report", "## 结论", "候选根因", "HikariCP 连接池耗尽", "## 排查与回滚预案")
                .doesNotContain("evidenceId", "{\"", "}]", "\"verdict\"");
        assertThat(content.getValue()).doesNotMatch(".*[0-9a-f]{8}-[0-9a-f]{4}-.*");
    }

    @Test void rejectsWhenNothingIsPublished() {
        when(reports.finalReport(task)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, true), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_NOT_PUBLISHED");
        verifyNoInteractions(knowledgeMapper);
    }

    @Test void rejectsWhenTheRunIsNotThePublishedOne() {
        when(reports.finalReport(task)).thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, "{}")));
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", UUID.randomUUID(), true), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_RUN_CHANGED");
        verifyNoInteractions(knowledgeMapper);
    }

    @Test void unparseablePublishedContentIsNeverImportedAsRawJson() {
        when(reports.finalReport(task))
                .thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, "not-json")));
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, true), "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("REPORT_CONTENT_INVALID");
        verifyNoInteractions(knowledgeMapper);
    }

    @Test void rejectsUnconfirmedImportsBeforeLookingUpTheReport() {
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, false), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("KNOWLEDGE_CONFIRMATION_REQUIRED");
        verifyNoInteractions(reports, knowledgeMapper);
    }
}
