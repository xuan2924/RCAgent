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
    record Key(UUID entryId, long entryVersion) {}
    record Ranked(Key key, double score) {}
    private final KnowledgeMapper knowledge;
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    private final EmbeddingConfigurationService configuration;
    /** Hot repeated queries share the paid query embedding; entries are invalidated by space key + short TTL. */
    private final Cache<String, String> queryVectors = Caffeine.newBuilder()
            .maximumSize(512).expireAfterWrite(Duration.ofSeconds(20)).build();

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
        var counts = configuration.counts(settings.version());
        String coverage = counts.pending() == 0 ? "READY" : "PARTIAL";
        var lexical = knowledge.lexicalCandidates(patterns(KnowledgeService.terms(normalized)));
        List<EmbeddingMapper.Scored> vectors = List.of();
        String degraded = null;
        if (!settings.enabled() || !provider.configured()) {
            degraded = "EMBEDDING_NOT_CONFIGURED";
        } else if (settings.dimensions() != EmbeddingVector.DIMENSIONS) {
            degraded = "EMBEDDING_DIMENSION_MISMATCH";
        } else if (!settings.providerIdentity().equals(provider.identity())) {
            degraded = "EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED";
        } else if (counts.ready() == 0) {
            degraded = "KNOWLEDGE_INDEX_NOT_READY";
        } else {
            String vector = null;
            // Only provider availability errors degrade. Database, cancellation and fencing errors propagate.
            try {
                String key = "query-vector:" + settings.version() + ":" + settings.providerIdentity() + ":"
                        + EmbeddingVector.DIMENSIONS + ":" + normalized;
                vector = queryVectors.get(key, ignored ->
                        EmbeddingVector.literal(provider.embedQuery(settings, normalized), EmbeddingVector.DIMENSIONS));
            } catch (BusinessException failure) {
                if (!FALLBACK_ERRORS.contains(failure.code())) throw failure;
                degraded = failure.code();
            }
            if (Thread.currentThread().isInterrupted()) throw EmbeddingErrors.error("EMBEDDING_INTERRUPTED");
            if (vector != null) {
                vectors = mapper.nearest(settings.version(), vector, settings.minimumScore(), 20);
            }
            if (mapper.settings().version() != settings.version()) {
                vectors = List.of();
                degraded = "EMBEDDING_CONFIGURATION_CHANGED";
                coverage = "PARTIAL";
            }
        }
        var lexicalKeys = lexical.stream().map(row -> new Key(row.id(), row.version())).toList();
        var vectorKeys = vectors.stream().filter(row -> row.score() >= settings.minimumScore())
            .map(row -> new Key(row.entryId(), row.entryVersion())).toList();
        var ranked = fuse(lexicalKeys, vectorKeys);
        Map<Key, KnowledgeEntry> current = new HashMap<>();
        if (!ranked.isEmpty()) {
            knowledge.findAll(ranked.stream().map(row -> row.key().entryId()).distinct().toList())
                .forEach(row -> current.put(new Key(row.id(), row.version()), row.view()));
        }
        var matches = ranked.stream().filter(row -> current.containsKey(row.key()))
            .map(row -> new Match(current.get(row.key()), row.score(), "RRF融合分(k=60)；不是余弦相似度、诊断置信度或当前观测")).toList();
        return new Result(degraded == null ? "HYBRID_RRF" : "KEYWORD", ObservationRedaction.redact(normalized),
            matches.stream().limit(limit).toList(), matches.size() > limit, coverage, degraded);
    }

    /** Rank fusion is independent of raw cosine scales and deterministic across database return order ties. */
    static List<Ranked> fuse(List<Key> lexical, List<Key> vectors) {
        Map<Key, Double> scores = new HashMap<>();
        for (var list : List.of(lexical, vectors)) {
            var unique = new LinkedHashSet<>(list);
            int rank = 0;
            for (var key : unique) {
                if (++rank > 20) break;
                scores.merge(key, 1.0 / (60 + rank), Double::sum);
            }
        }
        return scores.entrySet().stream().map(entry -> new Ranked(entry.getKey(), entry.getValue()))
            .sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(row -> row.key().entryId()).thenComparingLong(row -> row.key().entryVersion())).toList();
    }

    /** pg_trgm-backed ILIKE patterns; wildcard characters stay literal. */
    static List<String> patterns(List<String> terms) {
        return terms.stream().map(term -> "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%").toList();
    }
}
