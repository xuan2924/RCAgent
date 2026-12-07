package io.rcagent.knowledge;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import java.time.Duration;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public final class HybridKnowledgeSearch implements KnowledgeSearch {
    private static final Set<String> FALLBACK_ERRORS = Set.of("EMBEDDING_NOT_CONFIGURED", "EMBEDDING_BUSY",
        "EMBEDDING_PROVIDER_FAILED", "EMBEDDING_QUERY_TIMEOUT", "EMBEDDING_DIMENSION_MISMATCH",
        "EMBEDDING_NONFINITE_VECTOR", "EMBEDDING_ZERO_VECTOR");
    static final Duration INDEX_STATUS_TTL = Duration.ofSeconds(15);
    /** At most two chunks from one document keeps a long runbook from filling every slot. */
    static final int MAX_CHUNKS_PER_ENTRY = 2;

    record Ranked(UUID chunkId, double score) {}

    private record ChunkView(UUID entryId, long entryVersion, int chunkIndex, String headingPath, String content) {}

    private final KnowledgeMapper knowledge;
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    private final EmbeddingConfigurationService configuration;
    /** Hot repeated queries share the paid query embedding; entries are invalidated by space key + short TTL. */
    private final Cache<String, String> queryVectors = Caffeine.newBuilder()
            .maximumSize(512).expireAfterWrite(Duration.ofSeconds(20)).build();
    /** Index readiness is background state; COUNT(*) does not belong on every search. */
    private final Cache<Long, EmbeddingConfigurationService.EmbeddingCounts> indexStatus = Caffeine.newBuilder()
            .maximumSize(8).expireAfterWrite(INDEX_STATUS_TTL).build();

    @org.springframework.beans.factory.annotation.Autowired
    public HybridKnowledgeSearch(KnowledgeMapper knowledge, EmbeddingMapper mapper, EmbeddingProvider provider,
            EmbeddingConfigurationService configuration) {
        this.knowledge = knowledge;
        this.mapper = mapper;
        this.provider = provider;
        this.configuration = configuration;
    }

    @Override
    public Result search(String query, int limit) {
        String normalized = KnowledgeService.query(query, false);
        if (limit < 1 || limit > 5) throw KnowledgeService.invalid();
        if (Thread.currentThread().isInterrupted()) throw EmbeddingErrors.error("EMBEDDING_INTERRUPTED");
        var settings = mapper.settings();
        var counts = indexStatus.get(settings.version(), version -> configuration.counts(version));
        String coverage = counts.pending() == 0 ? "READY" : "PARTIAL";
        var lexical = knowledge.lexicalChunks(patterns(KnowledgeService.terms(normalized)));
        List<EmbeddingMapper.Scored> vectors = List.of();
        String degraded = null;
        if (!settings.enabled() || !provider.configured()) {
            degraded = "EMBEDDING_NOT_CONFIGURED";
        } else if (settings.dimensions() != 1024 && settings.dimensions() != 1536) {
            degraded = "EMBEDDING_DIMENSION_MISMATCH";
        } else if (!settings.providerIdentity().equals(provider.identity())) {
            degraded = "EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED";
        } else if (counts.ready() == 0) {
            // A blue/green rebuild explicitly degrades to keyword retrieval instead of a blackout.
            degraded = "KNOWLEDGE_INDEX_NOT_READY";
        } else {
            String vector = null;
            // Only provider availability errors degrade. Database, cancellation and fencing errors propagate.
            try {
                String key = "query-vector:" + settings.version() + ":" + settings.providerIdentity() + ":"
                        + settings.dimensions() + ":" + normalized;
                vector = queryVectors.get(key, ignored ->
                        EmbeddingVector.literal(provider.embedQuery(settings, normalized), settings.dimensions()));
            } catch (BusinessException failure) {
                if (!FALLBACK_ERRORS.contains(failure.code())) throw failure;
                degraded = failure.code();
            }
            if (Thread.currentThread().isInterrupted()) throw EmbeddingErrors.error("EMBEDDING_INTERRUPTED");
            if (vector != null) {
                vectors = settings.dimensions() == 1024
                        ? mapper.nearest1024(settings.version(), vector, settings.minimumScore(), 20)
                        : mapper.nearest1536(settings.version(), vector, settings.minimumScore(), 20);
            }
            if (mapper.settings().version() != settings.version()) {
                vectors = List.of();
                degraded = "EMBEDDING_CONFIGURATION_CHANGED";
                coverage = "PARTIAL";
            }
        }
        Map<UUID, ChunkView> chunks = new LinkedHashMap<>();
        lexical.forEach(row -> chunks.putIfAbsent(row.id(),
                new ChunkView(row.entryId(), row.entryVersion(), row.chunkIndex(), row.headingPath(), row.content())));
        vectors.forEach(row -> chunks.putIfAbsent(row.chunkId(),
                new ChunkView(row.entryId(), row.entryVersion(), row.chunkIndex(), row.headingPath(), row.content())));
        var lexicalIds = lexical.stream().map(KnowledgeMapper.ChunkRow::id).toList();
        var vectorIds = vectors.stream().filter(row -> row.score() >= settings.minimumScore())
                .map(EmbeddingMapper.Scored::chunkId).toList();
        var ranked = fuse(lexicalIds, vectorIds);
        Map<KnowledgeMapper.Row, KnowledgeEntry> entries = new HashMap<>();
        if (!ranked.isEmpty()) {
            var entryIds = chunks.values().stream().map(ChunkView::entryId).distinct().toList();
            knowledge.findAll(entryIds).forEach(row -> entries.put(row, row.view()));
        }
        List<Match> matches = new ArrayList<>();
        Map<UUID, Integer> perEntry = new HashMap<>();
        for (var row : ranked) {
            var chunk = chunks.get(row.chunkId());
            if (chunk == null) continue;
            var entry = entries.entrySet().stream()
                    .filter(candidate -> candidate.getValue().id().equals(chunk.entryId())
                            && candidate.getValue().version() == chunk.entryVersion())
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            // An updated or deleted entry can never be returned under its old chunk version.
            if (entry == null) continue;
            if (perEntry.merge(entry.id(), 1, Integer::sum) > MAX_CHUNKS_PER_ENTRY) continue;
            matches.add(new Match(entry,
                    new KnowledgeSearch.Chunk(row.chunkId(), chunk.chunkIndex(), chunk.headingPath(),
                            chunk.content(), chunk.content().length()),
                    row.score(), "RRF融合分(k=60)；不是余弦相似度、诊断置信度或当前观测"));
        }
        boolean more = matches.size() > limit;
        return new Result(degraded == null ? "HYBRID_RRF" : "KEYWORD", ObservationRedaction.redact(normalized),
            matches.stream().limit(limit).toList(), more, coverage, degraded);
    }

    /** Rank fusion is independent of raw cosine scales and deterministic across database return order ties. */
    static List<Ranked> fuse(List<UUID> lexical, List<UUID> vectors) {
        Map<UUID, Double> scores = new HashMap<>();
        for (var list : List.of(lexical, vectors)) {
            var unique = new LinkedHashSet<>(list);
            int rank = 0;
            for (var chunk : unique) {
                if (++rank > 20) break;
                scores.merge(chunk, 1.0 / (60 + rank), Double::sum);
            }
        }
        return scores.entrySet().stream().map(entry -> new Ranked(entry.getKey(), entry.getValue()))
            .sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(Ranked::chunkId)).toList();
    }

    /** pg_trgm-backed ILIKE patterns; wildcard characters stay literal. */
    static List<String> patterns(List<String> terms) {
        return terms.stream().map(term -> "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%").toList();
    }
}
