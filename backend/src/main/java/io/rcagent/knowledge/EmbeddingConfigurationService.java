package io.rcagent.knowledge;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Embedding configuration state: status, counts, explicit saves, retries and vector-space invalidation. */
@Service
public class EmbeddingConfigurationService {
    @Schema(name = "EmbeddingUpdate")
    public record Update(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String model,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int dimensions,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double minimumScore,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}
    @Schema(name = "EmbeddingCounts")
    public record Counts(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long pending,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long indexing,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long ready,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long failed) {
        public long total() { return pending + indexing + ready + failed; }
    }
    @Schema(name = "EmbeddingStatus")
    public record Status(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EmbeddingSettings settings,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean keyConfigured,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean providerMatches,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Counts counts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String executionState) {}
    private final EmbeddingMapper mapper;
    private final KnowledgeMapper knowledge;
    private final EmbeddingProvider provider;

    public EmbeddingConfigurationService(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider) {
        this.mapper = mapper;
        this.knowledge = knowledge;
        this.provider = provider;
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
        EmbeddingErrors.confirmed(input.confirmed());
        mapper.lockConfiguration();
        var current = mapper.settings();
        var next = new EmbeddingSettings(input.version(), input.enabled(), input.model(), input.dimensions(), input.minimumScore(), provider.identity());
        next.validate();
        if (next.enabled() && !provider.configured()) throw EmbeddingErrors.error("EMBEDDING_NOT_CONFIGURED");
        if (mapper.configure(next, actor) != 1) throw EmbeddingErrors.error("EMBEDDING_CONFIGURATION_CONFLICT");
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
        EmbeddingErrors.confirmed(consent);
        mapper.lockConfiguration();
        if (mapper.settings().version() != version) throw EmbeddingErrors.error("EMBEDDING_CONFIGURATION_CONFLICT");
        if (mapper.activeRequest().filter(r -> !r.expired()).isPresent()) throw EmbeddingErrors.error("EMBEDDING_BUSY");
        mapper.recoverRequests();
        mapper.releaseFailed(version);
        mapper.audit(version, "RETRY_FAILED", actor);
    }

    void available(EmbeddingSettings settings) {
        if (!settings.enabled() || !provider.configured()) throw EmbeddingErrors.error("EMBEDDING_NOT_CONFIGURED");
        if (!settings.providerIdentity().equals(provider.identity())) throw EmbeddingErrors.error("EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED");
    }
}
