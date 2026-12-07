package io.rcagent.knowledge;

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
    @Schema(name = "KnowledgePage")
    public record Page(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<KnowledgeEntry> entries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer nextOffset,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore) {}
    private final KnowledgeMapper mapper;
    public KnowledgeService(KnowledgeMapper mapper) { this.mapper = mapper; }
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
    public KnowledgeEntry importReport(UUID task, UUID runId, String title, String content, boolean confirmed, String actor) {
        requireConfirmation(confirmed);
        // Published report fields were sanitized before persistence; its immutable origin remains separate from editable source text.
        return insert(text(title, 200), text(content, 20000), "diagnostic-report:" + task + ":" + runId, task, runId, actor);
    }

    /** Callers that compose this service with other reads check confirmation before doing any lookup. */
    public static void requireConfirmation(boolean confirmed) {
        confirmed(confirmed);
    }
    @Transactional
    public KnowledgeEntry update(UUID id, Write input, String actor) {
        confirmed(input.confirmed());
        if (input.version() == null || input.version() < 1) throw invalid();
        String title = text(input.title(), 200);
        String content = text(input.content(), 20000);
        String source = text(input.source(), 1000);
        if (mapper.update(id, input.version(), title, content, source, actor) != 1) throw conflict();
        long nextVersion = input.version() + 1;
        mapper.audit(id, nextVersion, "UPDATE", actor, source);
        rebuildChunks(id, nextVersion, title, content);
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
        rebuildChunks(id, 1, title, content);
        return get(id);
    }

    /** Same transaction as the entry write; readers never observe a half-chunked entry. */
    private void rebuildChunks(UUID entryId, long entryVersion, String title, String content) {
        mapper.deleteChunks(entryId);
        int index = 0;
        for (var chunk : MarkdownChunker.chunk(title, content)) {
            mapper.insertChunk(
                    UUID.randomUUID(),
                    entryId,
                    entryVersion,
                    index++,
                    chunk.headingPath(),
                    chunk.content(),
                    chunk.charCount());
        }
    }

    /**
     * Whitespace terms plus Chinese character bigrams. A space-free Chinese query is one token to
     * {@code split("\\s+")}, so bigrams are what make it recall related chunks at all.
     */
    static List<String> terms(String query) {
        var base = Arrays.stream(query.toLowerCase(Locale.ROOT).split("\\s+"))
            .filter(term -> !term.isBlank()).distinct().limit(6).toList();
        if (base.stream().noneMatch(KnowledgeService::containsCjk)) return base;
        var expanded = new LinkedHashSet<String>(base);
        outer:
        for (String term : base) {
            if (!containsCjk(term)) continue;
            for (int index = 0; index + 2 <= term.length(); index++) {
                expanded.add(term.substring(index, index + 2));
                if (expanded.size() >= 12) break outer;
            }
        }
        return List.copyOf(expanded);
    }

    private static boolean containsCjk(String value) {
        return value.codePoints().anyMatch(point -> point >= 0x2E80 && point <= 0x9FFF);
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
