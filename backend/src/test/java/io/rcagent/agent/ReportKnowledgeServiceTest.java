package io.rcagent.agent;

import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.knowledge.KnowledgeMapper;
import io.rcagent.knowledge.KnowledgeService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportKnowledgeServiceTest {
    final AgentReportMapper reports = mock(AgentReportMapper.class);
    final KnowledgeMapper knowledgeMapper = mock(KnowledgeMapper.class);
    final KnowledgeService knowledge = new KnowledgeService(knowledgeMapper);
    final ReportKnowledgeService service = new ReportKnowledgeService(reports, knowledge);
    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();

    @Test void importsThePublishedReportUnderTheConfirmedRun() {
        when(reports.finalReport(task)).thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, "published content")));
        when(knowledgeMapper.find(any())).thenAnswer(call -> Optional.of(new KnowledgeMapper.Row(call.getArgument(0), "report",
                "published content", "diagnostic-report:" + task + ":" + run, 1, task, run, "admin", "admin", Instant.EPOCH, Instant.EPOCH)));
        var entry = service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, true), "admin");
        assertThat(entry.title()).isEqualTo("report");
        assertThat(entry.content()).isEqualTo("published content");
        verify(knowledgeMapper).insert(any(), eq("report"), eq("published content"), eq("diagnostic-report:" + task + ":" + run),
                eq(task), eq(run), eq("admin"));
        verify(knowledgeMapper).audit(any(), eq(1L), eq("REPORT_IMPORT"), eq("admin"), eq("diagnostic-report:" + task + ":" + run));
    }

    @Test void rejectsWhenNothingIsPublished() {
        when(reports.finalReport(task)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, true), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_NOT_PUBLISHED");
        verifyNoInteractions(knowledgeMapper);
    }

    @Test void rejectsWhenTheRunIsNotThePublishedOne() {
        when(reports.finalReport(task)).thenReturn(Optional.of(new AgentReportMapper.PublishedReport(run, "published content")));
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", UUID.randomUUID(), true), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_RUN_CHANGED");
        verifyNoInteractions(knowledgeMapper);
    }

    @Test void rejectsUnconfirmedImportsBeforeLookingUpTheReport() {
        assertThatThrownBy(() -> service.importReport(task, new ReportKnowledgeService.ReportImport("report", run, false), "admin"))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("KNOWLEDGE_CONFIRMATION_REQUIRED");
        verifyNoInteractions(reports, knowledgeMapper);
    }
}
