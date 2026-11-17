package io.rcagent.knowledge;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class KnowledgeServiceTest {
    final KnowledgeMapper mapper = mock(KnowledgeMapper.class);
    final AgentMapper reports = mock(AgentMapper.class);
    final KnowledgeService service = new KnowledgeService(mapper, reports);
    final UUID id = UUID.randomUUID();
    KnowledgeMapper.Row row(long version) { return new KnowledgeMapper.Row(id, "手册", "连接池检查步骤", "runbook", version, null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH); }
    @Test void emptyLibraryIsNormalAndMatchingInformationDoesNotInventConfidence() {
        when(mapper.lexicalCandidates(List.of("连接池"))).thenReturn(List.of());
        assertThat(service.search("连接池", 3).matches()).isEmpty();
        when(mapper.lexicalCandidates(List.of("连接池"))).thenReturn(List.of(row(1)));
        var result = service.search("连接池", 3);
        assertThat(result.mode()).isEqualTo("KEYWORD");
        assertThat(result.matches().getFirst().entry().source()).isEqualTo("runbook");
        assertThat(result.matches().getFirst().score()).isNull();
    }
    @Test void confirmationIsRequiredForAllMutationsAndReportsAreNotAutomaticallyImported() {
        var unconfirmed = new KnowledgeService.Write("title", "content", "source", 1L, false);
        assertThatThrownBy(() -> service.create(unconfirmed, "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(id, unconfirmed, "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.delete(id, new KnowledgeService.Confirmation(1, false), "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.fromReport(id, new KnowledgeService.ReportImport("report", UUID.randomUUID(), false), "admin")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(mapper, reports);
    }
    @Test void updatesAndDeletesAreVersionConditionalAndAuditedOnlyAfterSuccess() {
        var write = new KnowledgeService.Write("手册", "新内容", "runbook", 1L, true);
        assertThatThrownBy(() -> service.update(id, write, "admin")).isInstanceOf(BusinessException.class).extracting("code").isEqualTo("KNOWLEDGE_VERSION_CONFLICT");
        verify(mapper, never()).audit(any(), anyLong(), any(), any(), any());
        when(mapper.update(id, 1, "手册", "新内容", "runbook", "admin")).thenReturn(1);
        when(mapper.find(id)).thenReturn(Optional.of(row(2)));
        assertThat(service.update(id, write, "admin").version()).isEqualTo(2);
        verify(mapper).audit(id, 2, "UPDATE", "admin", "runbook");
        when(mapper.delete(id, 2)).thenReturn(1);
        service.delete(id, new KnowledgeService.Confirmation(2, true), "admin");
        verify(mapper).audit(id, 2, "DELETE", "admin", "runbook");
        when(mapper.lexicalCandidates(List.of("手册"))).thenReturn(List.of());
        assertThat(service.search("手册", 3).matches()).isEmpty();
    }
    @Test void reportImportRequiresThePublishedRunThatTheAdministratorConfirmed() {
        UUID run = UUID.randomUUID();
        when(reports.finalReport(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.fromReport(id, new KnowledgeService.ReportImport("report", run, true), "admin"))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_NOT_PUBLISHED");
        when(reports.finalReport(id)).thenReturn(Optional.of(new AgentMapper.PublishedReport(run, "published content")));
        assertThatThrownBy(() -> service.fromReport(id, new KnowledgeService.ReportImport("report", UUID.randomUUID(), true), "admin"))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("REPORT_RUN_CHANGED");
        verifyNoInteractions(mapper);
        when(mapper.find(any())).thenAnswer(call -> Optional.of(new KnowledgeMapper.Row(call.getArgument(0), "report", "published content", "source", 1, id, run, "admin", "admin", Instant.EPOCH, Instant.EPOCH)));
        service.fromReport(id, new KnowledgeService.ReportImport("report", run, true), "admin");
        verify(mapper).insert(any(), eq("report"), eq("published content"), eq("diagnostic-report:" + id + ":" + run), eq(id), eq(run), eq("admin"));
        verify(mapper).audit(any(), eq(1L), eq("REPORT_IMPORT"), eq("admin"), eq("diagnostic-report:" + id + ":" + run));
    }
    @Test void multiTermErrorCodesAreBoundedAndManagementUsesSeparatePagination() {
        assertThat(KnowledgeService.terms(" pool  E_CONN_RESET pool one two three four five "))
            .containsExactly("pool", "e_conn_reset", "one", "two", "three", "four");
        service.search("pool E_CONN_RESET", 3);
        verify(mapper).lexicalCandidates(List.of("pool", "e_conn_reset"));
        service.list("pool", 20);
        verify(mapper).listEntries("pool", 20, 21);
    }
    @Test void inputsAreBoundedAndSqlUsesLiteralMatchingAndVersionGuards() throws Exception {
        assertThatThrownBy(() -> service.search("", 3)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.search("query", 6)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.list("query", 10001)).isInstanceOf(BusinessException.class);
        var config = new Configuration(); config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try (var input = getClass().getClassLoader().getResourceAsStream("mappers/KnowledgeMapper.xml")) {
            new XMLMapperBuilder(input, config, "mappers/KnowledgeMapper.xml", config.getSqlFragments()).parse();
        }
        String search = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.listEntries").getBoundSql(Map.of()).getSql();
        assertThat(search).contains("POSITION(LOWER(?)", "LIMIT ? OFFSET ?").doesNotContain("LIKE", "${");
        String update = config.getMappedStatement("io.rcagent.knowledge.KnowledgeMapper.update").getBoundSql(Map.of()).getSql();
        assertThat(update).contains("version=version+1", "WHERE id=? AND version=?").doesNotContain("report_task=", "report_run=");
    }
}
