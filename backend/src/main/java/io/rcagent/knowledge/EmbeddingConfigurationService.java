package io.rcagent.knowledge;

import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Embedding configuration state: status, SQL counts, explicit saves and vector-space invalidation. */
@Service
public class EmbeddingConfigurationService {
    public record EmbeddingUpdate(long version, boolean enabled, String model, int dimensions, double minimumScore, boolean confirmed) {}
    public record EmbeddingCounts(long total, long ready, long pending) {}
    public record EmbeddingIndexer(boolean running, String lastErrorCode, int lastBatchSize, int lastPublished,
                          int lastFailed, Instant lastRunAt) {}
    public record EmbeddingStatus(EmbeddingSettings settings, boolean keyConfigured, boolean providerMatches,
                         EmbeddingCounts counts, EmbeddingIndexer indexer) {}
    private final EmbeddingMapper mapper;
    private final EmbeddingProvider provider;
    private final KnowledgeIndexWorker worker;

    public EmbeddingConfigurationService(EmbeddingMapper mapper, EmbeddingProvider provider, KnowledgeIndexWorker worker) {
        this.mapper = mapper;
        this.provider = provider;
        this.worker = worker;
    }

    public EmbeddingStatus status() {
        var settings = mapper.settings();
        var state = worker.state();
        return new EmbeddingStatus(settings, provider.configured(), settings.providerIdentity().equals(provider.identity()),
            counts(settings.version()), new EmbeddingIndexer(state.running(), state.lastErrorCode(), state.lastBatchSize(),
                state.lastPublished(), state.lastFailed(), state.lastRunAt()));
    }

    EmbeddingCounts counts(long version) {
        long total = mapper.totalChunks();
        long ready = mapper.readyChunks(version);
        return new EmbeddingCounts(total, ready, total - ready);
    }

    @Transactional
    EmbeddingStatus configure(EmbeddingUpdate input, String actor) {
        EmbeddingErrors.confirmed(input.confirmed());
        mapper.lockConfiguration();
        var current = mapper.settings();
        var next = new EmbeddingSettings(input.version(), input.enabled(), input.model(), input.dimensions(),
            input.minimumScore(), provider.identity());
        next.validate();
        if (next.enabled() && !provider.configured()) throw EmbeddingErrors.error("EMBEDDING_NOT_CONFIGURED");
        if (mapper.configure(next, actor) != 1) throw EmbeddingErrors.error("EMBEDDING_CONFIGURATION_CONFLICT");
        boolean spaceChanged = !Objects.equals(current.model(), next.model())
                || current.dimensions() != next.dimensions()
                || !Objects.equals(current.providerIdentity(), next.providerIdentity());
        long nextVersion = next.version() + 1;
        if (spaceChanged) {
            // Blue/green switch: keep the old version's vectors until the new version is fully
            // built. Search falls back to keyword retrieval while the new space is indexing, and
            // the worker removes superseded versions only after readiness reaches 100%.
            mapper.audit(nextVersion, "CONFIGURE_REINDEX", actor);
        } else {
            mapper.carryForwardVectors(current.version(), nextVersion);
            mapper.audit(nextVersion, "CONFIGURE_POLICY", actor);
        }
        return status();
    }
}
