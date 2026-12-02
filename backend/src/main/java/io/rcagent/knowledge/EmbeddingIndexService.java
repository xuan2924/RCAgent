package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Embedding index execution: idempotent requests, short admission/finish transactions and vector publication. */
@Service
public class EmbeddingIndexService {
    @Schema(name = "EmbeddingIndexResult")
    public record IndexResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String state,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID entryId) {}
    private final EmbeddingMapper mapper;
    private final KnowledgeMapper knowledge;
    private final EmbeddingProvider provider;
    private final EmbeddingConfigurationService configuration;
    private final TransactionTemplate transactions;

    public EmbeddingIndexService(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                                 EmbeddingConfigurationService configuration, PlatformTransactionManager transactionManager) {
        this.mapper = mapper;
        this.knowledge = knowledge;
        this.provider = provider;
        this.configuration = configuration;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setTimeout(5);
    }

    public IndexResult request(UUID requestId) {
        var request = mapper.request(requestId).orElseThrow(() -> new BusinessException(
                "EMBEDDING_REQUEST_NOT_FOUND", "索引请求不存在", HttpStatus.NOT_FOUND));
        return replay(request, request.version());
    }

    private record Admission(EmbeddingMapper.Job job, EmbeddingSettings settings, IndexResult replay) {}

    // The sole execution ledger is embedding_request. Remote inference is outside both short transactions.
    public IndexResult indexNext(long version, boolean consent, String actor, UUID requestId) {
        EmbeddingErrors.confirmed(consent);
        if (requestId == null) throw new BusinessException("INVALID_REQUEST", "需要请求标识", HttpStatus.BAD_REQUEST);
        var existing = mapper.request(requestId);
        if (existing.isPresent()) return replay(existing.get(), version);
        Admission admission = transactions.execute(status -> {
            mapper.lockConfiguration();
            var saved = mapper.request(requestId);
            if (saved.isPresent()) return new Admission(null, null, replay(saved.get(), version));
            var settings = mapper.settings();
            if (settings.version() != version) throw EmbeddingErrors.error("EMBEDDING_CONFIGURATION_CONFLICT");
            configuration.available(settings);
            mapper.activeRequest().ifPresent(active -> {
                throw EmbeddingErrors.error(active.expired() ? "EMBEDDING_RETRY_REQUIRED" : "EMBEDDING_BUSY");
            });
            var candidate = knowledge.nextPending(version);
            var row = candidate.flatMap(e -> knowledge.lockEntry(e.id()));
            var job = row.map(e -> new EmbeddingMapper.Job(e.id(), e.version(), version, e.title(), e.content(), e.source()))
                .orElseGet(() -> candidate.map(e -> new EmbeddingMapper.Job(e.id(), e.version(), version, "", "", "")).orElse(null));
            mapper.insertRequest(requestId, version, job, actor);
            if (row.isEmpty()) {
                String state = candidate.isEmpty() ? "NO_PENDING" : "STALE";
                EmbeddingErrors.requireCompletion(mapper.finishRequest(requestId, state, null));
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
            throw EmbeddingErrors.error("EMBEDDING_GENERATION_FAILED");
        }
        if (Thread.currentThread().isInterrupted()) {
            finish(requestId, admission.job(), null, "UNCERTAIN");
            throw EmbeddingErrors.error("EMBEDDING_INTERRUPTED");
        }
        return finish(requestId, admission.job(), vector, "READY");
    }

    private IndexResult replay(EmbeddingMapper.Request request, long version) {
        if (request.version() != version) throw EmbeddingErrors.error("EMBEDDING_REQUEST_CONFLICT");
        return new IndexResult(request.state().equals("RUNNING") && request.expired() ? "RETRY_REQUIRED" : request.state(), request.entryId());
    }

    private IndexResult finish(UUID requestId, EmbeddingMapper.Job job, String vector, String state) {
        return transactions.execute(status -> {
            // Same lock order as admission/recovery; knowledge updates lock only their own row.
            mapper.lockConfiguration();
            var request = mapper.lockRequest(requestId).orElseThrow(() -> EmbeddingErrors.error("EMBEDDING_REQUEST_CONFLICT"));
            if (!request.state().equals("RUNNING")) return new IndexResult(request.state(), request.entryId());
            if (request.expired()) {
                EmbeddingErrors.requireCompletion(mapper.finishRequest(requestId, "UNCERTAIN", "EMBEDDING_TIMEOUT"));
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
            EmbeddingErrors.requireCompletion(mapper.finishRequest(requestId, result, result.equals("FAILED") ? "EMBEDDING_GENERATION_FAILED" : null));
            return new IndexResult(result, job.entryId());
        });
    }

    static String vector(float[] vector, int dimensions) {
        if (vector == null || vector.length != dimensions) throw EmbeddingErrors.error("EMBEDDING_DIMENSION_MISMATCH");
        double norm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) throw EmbeddingErrors.error("EMBEDDING_NONFINITE_VECTOR");
            norm += (double) value * value;
        }
        if (norm == 0) throw EmbeddingErrors.error("EMBEDDING_ZERO_VECTOR");
        double magnitude = Math.sqrt(norm);
        var result = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) result.append(',');
            result.append(Float.toString((float) (vector[i] / magnitude)));
        }
        return result.append(']').toString();
    }
}
