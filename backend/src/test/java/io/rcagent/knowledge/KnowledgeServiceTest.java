package io.rcagent.knowledge;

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
    final KnowledgeService service = new KnowledgeService(mapper);
    final UUID id = UUID.randomUUID();
    KnowledgeMapper.Row row(long version) { return new KnowledgeMapper.Row(id, "手册", "连接池检查步骤", "runbook", version, null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH); }
    @Test void confirmationIsRequiredForAllMutations() {
        var unconfirmed = new KnowledgeService.Write("title", "content", "source", 1L, false);
        assertThatThrownBy(() -> service.create(unconfirmed, "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(id, unconfirmed, "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.delete(id, new KnowledgeService.Confirmation(1, false), "admin")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.importReport(id, UUID.randomUUID(), "report", "content", false, "admin")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(mapper);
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
    }
    @Test void writesRebuildMarkdownChunksInTheSameServiceCall() {
        when(mapper.find(any())).thenReturn(Optional.of(row(1)));
        service.create(new KnowledgeService.Write("手册", "# 手册\n\n连接池排查正文", "runbook", null, true), "admin");
        verify(mapper).deleteChunks(any());
        verify(mapper, atLeastOnce()).insertChunk(any(), any(), eq(1L), anyInt(), anyString(), anyString(), anyInt());
        verify(mapper, atLeastOnce()).insertChunk(any(), any(), eq(1L), eq(0), eq("手册"), anyString(), anyInt());
    }

    @Test void managementUsesSeparatePagination() {
        service.list("pool", 20);
        verify(mapper).listEntries("pool", 20, 21);
    }
    @Test void inputsAreBoundedAndSqlUsesLiteralMatchingAndVersionGuards() throws Exception {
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
