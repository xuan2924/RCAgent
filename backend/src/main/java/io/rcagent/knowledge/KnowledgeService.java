package io.rcagent.knowledge;

import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.common.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class KnowledgeService {
    @Schema(name = "KnowledgeWrite")
    public record Write(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String content,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Long version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}
    @Schema(name = "KnowledgeConfirmation")
    public record Confirmation(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}
    @Schema(name = "KnowledgeReportImport")
    public record ReportImport(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID runId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}
    @Schema(name = "KnowledgePage")
    public record Page(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<KnowledgeEntry> entries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer nextOffset,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore) {}
    private final KnowledgeMapper mapper;
    private final AgentReportMapper reports;
    public KnowledgeService(KnowledgeMapper mapper, AgentReportMapper reports) { this.mapper = mapper; this.reports = reports; }
    public Page list(String query, int offset) {
        if (offset < 0 || offset > 10000) throw invalid();
        var rows = mapper.listEntries(query(query, true), offset, 21);
        boolean more = rows.size() > 20;
        return new Page(rows.stream().limit(20).map(KnowledgeMapper.Row::view).toList(), more && offset < 10000 ? Math.min(10000, offset + 20) : null, more);
    }
    public KnowledgeEntry get(UUID id) { return mapper.find(id).orElseThrow(() -> new BusinessException("KNOWLEDGE_NOT_FOUND", "知识条目不存在", HttpStatus.NOT_FOUND)).view(); }
    @Transactional
    public KnowledgeEntry create(Write input, String actor) {
        confirmed(input.confirmed());
        return insert(text(input.title(), 200), text(input.content(), 20000), text(input.source(), 1000), null, null, actor);
    }
    @Transactional
    public KnowledgeEntry fromReport(UUID task, ReportImport input, String actor) {
        confirmed(input.confirmed());
        var report = reports.finalReport(task).orElseThrow(() -> new BusinessException("REPORT_NOT_PUBLISHED", "没有已发布报告可入库", HttpStatus.CONFLICT));
        if (!report.runId().equals(input.runId())) throw new BusinessException("REPORT_RUN_CHANGED", "请重新核对要入库的报告运行", HttpStatus.CONFLICT);
        // Published report fields were sanitized before persistence; its immutable origin remains separate from editable source text.
        return insert(text(input.title(), 200), text(report.content(), 20000), "diagnostic-report:" + task + ":" + report.runId(), task, report.runId(), actor);
    }
    @Transactional
    public KnowledgeEntry update(UUID id, Write input, String actor) {
        confirmed(input.confirmed());
        if (input.version() == null || input.version() < 1) throw invalid();
        String source = text(input.source(), 1000);
        if (mapper.update(id, input.version(), text(input.title(), 200), text(input.content(), 20000), source, actor) != 1) throw conflict();
        mapper.audit(id, input.version() + 1, "UPDATE", actor, source);
        return get(id);
    }
    @Transactional
    public void delete(UUID id, Confirmation input, String actor) {
        confirmed(input.confirmed()); if (input.version() < 1) throw invalid();
        var previous = mapper.find(id).orElseThrow(KnowledgeService::conflict);
        if (previous.version() != input.version() || mapper.delete(id, input.version()) != 1) throw conflict();
        mapper.audit(id, input.version(), "DELETE", actor, previous.source());
    }
    private KnowledgeEntry insert(String title, String content, String source, UUID task, UUID run, String actor) {
        UUID id = UUID.randomUUID();
        try { mapper.insert(id, title, content, source, task, run, actor); }
        catch (DuplicateKeyException duplicate) { throw new BusinessException("KNOWLEDGE_DUPLICATE", "此报告已入库，请更新已有条目", HttpStatus.CONFLICT); }
        mapper.audit(id, 1, task == null ? "IMPORT" : "REPORT_IMPORT", actor, source);
        return get(id);
    }
    static List<String> terms(String query) {
        return Arrays.stream(query.toLowerCase(Locale.ROOT).split("\\s+"))
            .filter(term -> !term.isBlank()).distinct().limit(6).toList();
    }
    static String query(String query, boolean blankAllowed) {
        if (query == null) query = "";
        query = query.trim();
        if (query.length() > 200 || !blankAllowed && query.isEmpty()) throw invalid();
        return query;
    }
    private static String text(String value, int maximum) {
        if (value == null || value.isBlank() || value.length() > maximum) throw invalid();
        String redacted = ObservationRedaction.redact(value.trim());
        if (redacted.length() > maximum) throw invalid();
        return redacted;
    }
    private static void confirmed(boolean confirmed) {
        if (!confirmed) throw new BusinessException("KNOWLEDGE_CONFIRMATION_REQUIRED", "请显式确认知识变更", HttpStatus.CONFLICT);
    }
    static BusinessException invalid() { return new BusinessException("KNOWLEDGE_INPUT_INVALID", "知识标题/内容/来源/检索范围无效", HttpStatus.BAD_REQUEST); }
    private static BusinessException conflict() { return new BusinessException("KNOWLEDGE_VERSION_CONFLICT", "条目已被修改或删除，请刷新后重新确认", HttpStatus.CONFLICT); }
}
