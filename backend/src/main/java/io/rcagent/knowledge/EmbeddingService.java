package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EmbeddingService {
    public record Update(long version, boolean enabled, String model, int dimensions, double minimumScore, boolean confirmed) {}
    public record Status(EmbeddingSettings settings, boolean keyConfigured, boolean providerMatches, EmbeddingMapper.Counts counts, String executionState) {}
    public record IndexResult(String state, UUID entryId) {}
    private final java.util.concurrent.Semaphore generation = new java.util.concurrent.Semaphore(1);
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    private final RedisEmbeddingCoordination coordination;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    public EmbeddingService(EmbeddingMapper mapper, EmbeddingProvider provider, RedisEmbeddingCoordination coordination,
                            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.mapper=mapper; this.provider=provider; this.coordination=coordination;
        this.transactions=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.transactions.setTimeout(5);
    }
    public Status status() {
        var settings=mapper.settings();
        String executionState=mapper.activeRequest().map(r -> r.expired() ? "RETRY_REQUIRED" : "PROCESSING")
            .orElseGet(() -> mapper.hasIndexing() ? "RETRY_REQUIRED" : "IDLE");
        return new Status(settings,provider.configured(),settings.providerIdentity().equals(provider.identity()),mapper.counts(settings.version()),executionState);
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
        if(!generation.tryAcquire()) throw error("EMBEDDING_BUSY");
        try {
            mapper.lockConfiguration();
            if (mapper.settings().version()!=version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
            if(mapper.activeRequest().filter(r -> !r.expired()).isPresent()) throw error("EMBEDDING_BUSY");
            mapper.recoverRequests();
            mapper.retry(version); mapper.audit(version,"RETRY_FAILED",actor);
        } finally { generation.release(); }
    }
    // Claim and publication are short SQL operations. Remote inference never runs inside a DB transaction.
    public IndexResult indexNext(long version, boolean consent, String actor, UUID requestId) {
        confirmed(consent);
        if(requestId==null) throw new BusinessException("INVALID_REQUEST","需要请求标识",HttpStatus.BAD_REQUEST);
        var existing=mapper.request(requestId);
        if(existing.isPresent()) return replay(existing.get(),version);
        if (!generation.tryAcquire()) throw error("EMBEDDING_BUSY");
        UUID owner=UUID.randomUUID();
        boolean acquired=false;
        try {
            acquired=coordination.acquire(owner);
            if(!acquired) throw error("EMBEDDING_BUSY");
            return generate(version,actor,requestId,owner);
        } finally {
            if(acquired) coordination.release(owner);
            generation.release();
        }
    }
    private record Admission(EmbeddingMapper.Job job, IndexResult replay) {}
    private IndexResult replay(EmbeddingMapper.Request request,long version) {
        if(request.version()!=version) throw error("EMBEDDING_REQUEST_CONFLICT");
        return new IndexResult(request.state().equals("PROCESSING") && request.expired() ? "RETRY_REQUIRED" : request.state(),request.entryId());
    }
    private IndexResult generate(long version,String actor,UUID requestId,UUID owner) {
        UUID token=UUID.randomUUID();
        Admission admission=transactions.execute(status -> {
            mapper.lockConfiguration();
            var existing=mapper.request(requestId);
            if(existing.isPresent()) return new Admission(null,replay(existing.get(),version));
            var settings=mapper.settings();
            if(settings.version()!=version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
            available(settings);
            mapper.activeRequest().ifPresent(active -> {
                throw error(active.expired() ? "EMBEDDING_RETRY_REQUIRED" : "EMBEDDING_BUSY");
            });
            if(mapper.hasIndexing()) throw error("EMBEDDING_RETRY_REQUIRED");
            mapper.insertRequest(requestId,version);
            var candidate=mapper.claim(version,token);
            if(candidate.isEmpty()) {
                requireRequestCompletion(mapper.finishRequest(requestId,"NO_PENDING",null));
                return new Admission(null,new IndexResult("NO_PENDING",null));
            }
            mapper.audit(version,"INDEX_NEXT",actor);
            return new Admission(candidate.get(),null);
        });
        if(admission.replay()!=null) return admission.replay();
        var job=admission.job();
        try {
            var settings=mapper.settings();
            if(settings.version()!=version) return finish(requestId,job,token,null,"STALE");
            if(Thread.currentThread().isInterrupted() || !coordination.owned(owner))
                return finish(requestId,job,token,null,"RETRY_REQUIRED");
            String vector=vector(provider.embed(settings,String.join("\n",job.title(),job.content(),job.source())),settings.dimensions());
            if(Thread.currentThread().isInterrupted() || !coordination.owned(owner))
                return finish(requestId,job,token,null,"RETRY_REQUIRED");
            return finish(requestId,job,token,vector,"READY");
        } catch (RuntimeException failure) {
            if(failure instanceof BusinessException business && business.code().equals("EMBEDDING_RETRY_REQUIRED")) throw business;
            finish(requestId,job,token,null,"FAILED");
            if(failure instanceof BusinessException business && business.code().equals("EMBEDDING_COORDINATION_UNAVAILABLE")) throw business;
            throw error("EMBEDDING_GENERATION_FAILED");
        }
    }
    private IndexResult finish(UUID requestId,EmbeddingMapper.Job job,UUID token,String vector,String state) {
        return transactions.execute(status -> {
            String result=state;
            int changed=vector!=null ? mapper.complete(job,token,vector) : mapper.fail(job,token);
            if(changed==0) result="STALE";
            else if(changed!=1) throw error("EMBEDDING_RETRY_REQUIRED");
            // This final, lock-after-wait lease check fences the entire transaction.
            // A zero-row request update must roll back any preceding vector mutation.
            requireRequestCompletion(mapper.finishRequest(requestId,result,job.entryId()));
            return new IndexResult(result,job.entryId());
        });
    }
    private static void requireRequestCompletion(int changed) {
        if(changed!=1) throw error("EMBEDDING_RETRY_REQUIRED");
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
