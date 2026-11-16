package io.rcagent.knowledge;

import io.rcagent.common.ObservationRedaction;
import java.util.List;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

@Service
@Primary
public final class VectorKnowledgeSearch implements KnowledgeSearch {
    private final KnowledgeService keyword;
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    private final EmbeddingService indexing;
    public VectorKnowledgeSearch(KnowledgeService keyword, EmbeddingMapper mapper, EmbeddingProvider provider, EmbeddingService indexing) {
        this.keyword=keyword; this.mapper=mapper; this.provider=provider; this.indexing=indexing;
    }
    public Result search(String query, int limit) {
        var settings=mapper.settings();
        if (!settings.enabled()) return keyword.search(query,limit);
        if(query==null || query.isBlank() || query.trim().length()>200 || limit<1 || limit>5)
            throw EmbeddingService.error("KNOWLEDGE_INPUT_INVALID");
        indexing.available(settings);
        var counts=ready(settings.version());
        if(counts.total()==0) return new Result("VECTOR_COSINE",ObservationRedaction.redact(query.trim()),List.of(),false);
        String vector=EmbeddingService.vector(provider.embed(settings,query.trim()),settings.dimensions());
        var rows=mapper.nearest(settings.version(),vector,settings.minimumScore(),limit+1);
        // A changed model/dimension must not relabel old results; pending entries must not silently disappear.
        if(mapper.settings().version()!=settings.version()) throw EmbeddingService.error("EMBEDDING_CONFIGURATION_CONFLICT");
        ready(settings.version());
        return new Result("VECTOR_COSINE",ObservationRedaction.redact(query.trim()),rows.stream().limit(limit)
            .map(row -> new Match(row.view(),Math.max(-1,Math.min(1,row.score())),"余弦相似度[-1,1]；语义接近，不是诊断置信度或当前观测")).toList(),rows.size()>limit);
    }
    private EmbeddingMapper.Counts ready(long version) {
        var counts=mapper.counts(version);
        if(counts.pending()+counts.indexing()+counts.failed()>0) throw EmbeddingService.error("KNOWLEDGE_INDEX_NOT_READY");
        return counts;
    }
}
