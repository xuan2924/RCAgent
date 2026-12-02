package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class EmbeddingService {
    public record Update(long version, boolean enabled, String model, int dimensions, double minimumScore, boolean confirmed) {}
    public record Counts(long pending, long indexing, long ready, long failed) {
        public long total() { return pending + indexing + ready + failed; }
    }
    public record Status(EmbeddingSettings settings, boolean keyConfigured, boolean providerMatches, Counts counts, String executionState) {}
    public record IndexResult(String state, UUID entryId) {}
    private final EmbeddingMapper mapper;
    private final KnowledgeMapper knowledge;
    private final EmbeddingProvider provider;
    private final TransactionTemplate transactions;

    public EmbeddingService(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                            PlatformTransactionManager transactionManager) {
        this.mapper = mapper;
        this.knowledge = knowledge;
        this.provider = provider;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setTimeout(5);
    }

    public Status status() {
        var settings = mapper.settings();
        String execution = mapper.activeRequest().map(r -> r.expired() ? "RETRY_REQUIRED" : "PROCESSING").orElse("IDLE");
        return new Status(settings, provider.configured(), settings.providerIdentity().equals(provider.identity()),
            counts(settings.version()), execution);
    }

    Counts counts(long version) {
        var published = publishedVersions(version);
        var entries = knowledge.versions();
        long ready = entries.stream().filter(e -> Objects.equals(published.get(e.id()), e.version())).count();
        return new Counts(entries.size() - ready, 0, ready, 0);
    }

    private Map<UUID, Long> publishedVersions(long version) {
        Map<UUID, Long> published = new HashMap<>();
        mapper.published(version).forEach(row -> published.put(row.entryId(), row.entryVersion()));
        return published;
    }

    @Transactional
    public Status configure(Update input, String actor) {
        confirmed(input.confirmed());
        mapper.lockConfiguration();
        var current = mapper.settings();
        var next = new EmbeddingSettings(input.version(), input.enabled(), input.model(), input.dimensions(), input.minimumScore(), provider.identity());
        next.validate();
        if (next.enabled() && !provider.configured()) throw error("EMBEDDING_NOT_CONFIGURED");
        if (mapper.configure(next, actor) != 1) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
        boolean spaceChanged = !Objects.equals(current.model(), next.model())
                || current.dimensions() != next.dimensions()
                || !Objects.equals(current.providerIdentity(), next.providerIdentity());
        long nextVersion = next.version() + 1;
        if (spaceChanged) {
            mapper.invalidateAll(nextVersion);
            mapper.audit(nextVersion, "CONFIGURE_REINDEX", actor);
        } else {
            mapper.carryForwardVectors(current.version(), nextVersion);
            mapper.audit(nextVersion, "CONFIGURE_POLICY", actor);
        }
        return status();
    }

    @Transactional
    public void retryFailed(long version, boolean consent, String actor) {
        confirmed(consent);
        mapper.lockConfiguration();
        if (mapper.settings().version() != version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
        if (mapper.activeRequest().filter(r -> !r.expired()).isPresent()) throw error("EMBEDDING_BUSY");
        mapper.recoverRequests();
        mapper.releaseFailed(version);
        mapper.audit(version, "RETRY_FAILED", actor);
    }

    public IndexResult request(UUID requestId) {
        var request = mapper.request(requestId).orElseThrow(() -> new BusinessException(
                "EMBEDDING_REQUEST_NOT_FOUND", "索引请求不存在", HttpStatus.NOT_FOUND));
        return replay(request, request.version());
    }

    private record Admission(EmbeddingMapper.Job job, EmbeddingSettings settings, IndexResult replay) {}

    // The sole execution ledger is embedding_request. Remote inference is outside both short transactions.
    public IndexResult indexNext(long version, boolean consent, String actor, UUID requestId) {
        confirmed(consent);
        if (requestId == null) throw new BusinessException("INVALID_REQUEST", "需要请求标识", HttpStatus.BAD_REQUEST);
        var existing = mapper.request(requestId);
        if (existing.isPresent()) return replay(existing.get(), version);
        Admission admission = transactions.execute(status -> {
            mapper.lockConfiguration();
            var saved = mapper.request(requestId);
            if (saved.isPresent()) return new Admission(null, null, replay(saved.get(), version));
            var settings = mapper.settings();
            if (settings.version() != version) throw error("EMBEDDING_CONFIGURATION_CONFLICT");
            available(settings);
            mapper.activeRequest().ifPresent(active -> {
                throw error(active.expired() ? "EMBEDDING_RETRY_REQUIRED" : "EMBEDDING_BUSY");
            });
            var candidate = knowledge.nextPending(version);
            var row = candidate.flatMap(e -> knowledge.lockEntry(e.id()));
            var job = row.map(e -> new EmbeddingMapper.Job(e.id(), e.version(), version, e.title(), e.content(), e.source()))
                .orElseGet(() -> candidate.map(e -> new EmbeddingMapper.Job(e.id(), e.version(), version, "", "", "")).orElse(null));
            mapper.insertRequest(requestId, version, job, actor);
            if (row.isEmpty()) {
                String state = candidate.isEmpty() ? "NO_PENDING" : "STALE";
                requireCompletion(mapper.finishRequest(requestId, state, null));
                return new Admission(null, settings, new IndexResult(state, job == null ? null : job.entryId()));
            }
            mapper.audit(version, "INDEX_NEXT", actor);
            return new Admission(job, settings, null);
        });
        if (admission.replay() != null) return admission.replay();
        String vector;
        try {
            vector = vector(provider.embed(admission.settings(), String.join("\n", admission.job().title(),
                admission.job().content(), admission.job().source())), admission.settings().dimensions());
        } catch (RuntimeException failure) {
            finish(requestId, admission.job(), null, Thread.currentThread().isInterrupted() ? "UNCERTAIN" : "FAILED");
            throw error("EMBEDDING_GENERATION_FAILED");
        }
        if (Thread.currentThread().isInterrupted()) {
            finish(requestId, admission.job(), null, "UNCERTAIN");
            throw error("EMBEDDING_INTERRUPTED");
        }
        return finish(requestId, admission.job(), vector, "READY");
    }

    private IndexResult replay(EmbeddingMapper.Request request, long version) {
        if (request.version() != version) throw error("EMBEDDING_REQUEST_CONFLICT");
        return new IndexResult(request.state().equals("RUNNING") && request.expired() ? "RETRY_REQUIRED" : request.state(), request.entryId());
    }

    private IndexResult finish(UUID requestId, EmbeddingMapper.Job job, String vector, String state) {
        return transactions.execute(status -> {
            // Same lock order as admission/recovery; knowledge updates lock only their own row.
            mapper.lockConfiguration();
            var request = mapper.lockRequest(requestId).orElseThrow(() -> error("EMBEDDING_REQUEST_CONFLICT"));
            if (!request.state().equals("RUNNING")) return new IndexResult(request.state(), request.entryId());
            if (request.expired()) {
                requireCompletion(mapper.finishRequest(requestId, "UNCERTAIN", "EMBEDDING_TIMEOUT"));
                return new IndexResult("UNCERTAIN", job.entryId());
            }
            var current = knowledge.lockEntry(job.entryId());
            var settings = mapper.settings();
            boolean valid = settings.enabled() && settings.version() == job.configurationVersion()
                && request.version() == job.configurationVersion() && Objects.equals(request.entryId(), job.entryId())
                && Objects.equals(request.entryVersion(), job.entryVersion())
                && current.filter(e -> e.version() == job.entryVersion()).isPresent();
            String result = valid ? state : "STALE";
            if (valid && vector != null) mapper.publish(job, vector);
            requireCompletion(mapper.finishRequest(requestId, result, result.equals("FAILED") ? "EMBEDDING_GENERATION_FAILED" : null));
            return new IndexResult(result, job.entryId());
        });
    }

    private static void requireCompletion(int changed) {
        if (changed != 1) throw error("EMBEDDING_RETRY_REQUIRED");
    }

    void available(EmbeddingSettings settings) {
        if (!settings.enabled() || !provider.configured()) throw error("EMBEDDING_NOT_CONFIGURED");
        if (!settings.providerIdentity().equals(provider.identity())) throw error("EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED");
    }

    static String vector(float[] vector, int dimensions) {
        if (vector == null || vector.length != dimensions) throw error("EMBEDDING_DIMENSION_MISMATCH");
        double norm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) throw error("EMBEDDING_NONFINITE_VECTOR");
            norm += (double) value * value;
        }
        if (norm == 0) throw error("EMBEDDING_ZERO_VECTOR");
        double magnitude = Math.sqrt(norm);
        var result = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) result.append(',');
            result.append(Float.toString((float) (vector[i] / magnitude)));
        }
        return result.append(']').toString();
    }

    private static void confirmed(boolean value) {
        if (!value) throw error("EMBEDDING_CONFIRMATION_REQUIRED");
    }

    static BusinessException error(String code) {
        return new BusinessException(code, "Embedding配置或索引尚不可用，请查看配置与索引状态后重试", HttpStatus.CONFLICT);
    }
}
