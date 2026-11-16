package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmbeddingService {
    public record Update(long version, boolean enabled, String model, int dimensions, double minimumScore, boolean confirmed) {}
    public record Status(EmbeddingSettings settings, boolean keyConfigured, boolean providerMatches, EmbeddingMapper.Counts counts) {}
    public record IndexResult(String state, UUID entryId) {}
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    public EmbeddingService(EmbeddingMapper mapper, EmbeddingProvider provider) { this.mapper=mapper; this.provider=provider; }
    public Status status() {
        var settings=mapper.settings();
        return new Status(settings,provider.configured(),settings.providerIdentity().equals(provider.identity()),mapper.counts(settings.version()));
    }
    @Transactional
    public Status configure(Update input, String actor) {
        confirmed(input.confirmed());
        var next=new EmbeddingSettings(input.version(),input.enabled(),input.model(),input.dimensions(),input.minimumScore(),provider.identity());
        next.validate();
        if (next.enabled() && !provider.configured()) throw error("EMBEDDING_NOT_CONFIGURED");
        if (mapper.configure(next,actor)!=1) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
        mapper.invalidateAll(next.version()+1);
        mapper.audit(next.version()+1,"CONFIGURE_REINDEX",actor);
        return status();
    }
    @Transactional
    public void retryFailed(long version, boolean consent, String actor) {
        confirmed(consent);
        if (mapper.settings().version()!=version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
        mapper.retry(version); mapper.audit(version,"RETRY_FAILED",actor);
    }
    // Claim and publication are short SQL operations. Remote inference never runs inside a DB transaction.
    public IndexResult indexNext(long version, boolean consent, String actor) {
        confirmed(consent);
        var settings=mapper.settings();
        if (settings.version()!=version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
        available(settings);
        UUID token=UUID.randomUUID();
        var candidate=mapper.claim(version,token);
        if (candidate.isEmpty()) return new IndexResult("NO_PENDING",null);
        var job=candidate.get();
        mapper.audit(version,"INDEX_NEXT",actor);
        try {
            String vector=vector(provider.embed(settings,job.title()+"\n"+job.content()+"\n"+job.source()),settings.dimensions());
            return new IndexResult(mapper.complete(job,token,vector)==1 ? "READY" : "STALE",job.entryId());
        } catch (RuntimeException failure) {
            mapper.fail(job,token);
            throw error("EMBEDDING_GENERATION_FAILED");
        }
    }
    void available(EmbeddingSettings settings) {
        if (!settings.enabled() || !provider.configured()) throw error("EMBEDDING_NOT_CONFIGURED");
        if (!settings.providerIdentity().equals(provider.identity())) throw error("EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED");
    }
    static String vector(float[] vector, int dimensions) {
        if (vector==null || vector.length!=dimensions) throw error("EMBEDDING_DIMENSION_MISMATCH");
        double norm=0;
        for (float value:vector) {
            if (!Float.isFinite(value)) throw error("EMBEDDING_NONFINITE_VECTOR");
            norm+=(double)value*value;
        }
        if(norm==0) throw error("EMBEDDING_ZERO_VECTOR");
        // Unit normalization preserves cosine order and prevents float accumulator overflow in pgvector.
        double magnitude=Math.sqrt(norm);
        var result=new StringBuilder("[");
        for(int i=0;i<vector.length;i++) {
            if(i>0) result.append(',');
            result.append(Float.toString((float)(vector[i]/magnitude)));
        }
        return result.append(']').toString();
    }
    private static void confirmed(boolean value) { if(!value) throw error("EMBEDDING_CONFIRMATION_REQUIRED"); }
    static BusinessException error(String code) {
        return new BusinessException(code,"Embedding配置或索引尚不可用，请查看配置与索引状态后重试",HttpStatus.CONFLICT);
    }
}
