package io.rcagent.knowledge;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import io.rcagent.common.BusinessException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(EmbeddingProperties.class)
public final class OpenAiEmbeddingProvider implements EmbeddingProvider {
    static final int MAX_INPUT_CHARACTERS = 22000;
    static final int MAX_INDEX_SEGMENTS = 32;

    /** Indexing and query use separate permits so a rebuild cannot starve online retrieval. */
    private final Semaphore indexPermits;
    private final Semaphore queryPermits;
    private final EmbeddingProperties properties;
    private final Function<EmbeddingSettings, EmbeddingModel> models;
    private final Function<EmbeddingSettings, EmbeddingModel> queryModels;
    /** One model (and therefore one HTTP connection pool) per space, reused across batches. */
    private final Map<ModelKey, EmbeddingModel> indexModelCache = new ConcurrentHashMap<>();
    private final Map<ModelKey, EmbeddingModel> queryModelCache = new ConcurrentHashMap<>();

    private record ModelKey(String model, int dimensions) {}

    @Autowired
    public OpenAiEmbeddingProvider(EmbeddingProperties properties) {
        this(properties, indexingFactory(properties), queryFactory(properties));
    }

    OpenAiEmbeddingProvider(EmbeddingProperties properties, Function<EmbeddingSettings, EmbeddingModel> models) {
        this(properties, models, models);
    }

    OpenAiEmbeddingProvider(EmbeddingProperties properties, Function<EmbeddingSettings, EmbeddingModel> models,
                            Function<EmbeddingSettings, EmbeddingModel> queryModels) {
        this.properties = properties;
        this.models = models;
        this.queryModels = queryModels;
        this.indexPermits = new Semaphore(properties.indexConcurrency());
        this.queryPermits = new Semaphore(properties.queryConcurrency());
    }

    private static Function<EmbeddingSettings, EmbeddingModel> indexingFactory(EmbeddingProperties properties) {
        return settings -> OpenAiEmbeddingModel.builder().baseUrl(properties.baseUrl()).apiKey(properties.apiKey())
                .modelName(settings.model()).dimensions(settings.dimensions()).maxRetries(0)
                .maxSegmentsPerBatch(MAX_INDEX_SEGMENTS)
                .timeout(Duration.ofSeconds(30))
                .httpClientBuilder(new EmbeddingHttp(Duration.ofSeconds(30),
                        EmbeddingHttp.MAX_BATCH_RESPONSE_BYTES))
                .logRequests(false).logResponses(false).build();
    }

    private static Function<EmbeddingSettings, EmbeddingModel> queryFactory(EmbeddingProperties properties) {
        return settings -> OpenAiEmbeddingModel.builder().baseUrl(properties.baseUrl()).apiKey(properties.apiKey())
                .modelName(settings.model()).dimensions(settings.dimensions()).maxRetries(0)
                .maxSegmentsPerBatch(1)
                .timeout(QueryEmbeddingHttp.TIMEOUT).httpClientBuilder(new QueryEmbeddingHttp())
                .logRequests(false).logResponses(false).build();
    }

    public boolean configured() {
        try {
            URI uri = URI.create(properties.baseUrl());
            boolean scheme =
                    "https".equals(uri.getScheme())
                            || (properties.allowInsecureHttp() && "http".equals(uri.getScheme()));
            return scheme && uri.getHost() != null && uri.getUserInfo() == null
                && uri.getQuery() == null && uri.getFragment() == null && !properties.apiKey().isBlank()
                && !properties.spaceId().isBlank() && properties.spaceId().length() <= 128;
        } catch (IllegalArgumentException e) { return false; }
    }

    public String identity() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                (properties.baseUrl() + "\n" + properties.spaceId()).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw failure("EMBEDDING_IDENTITY_UNAVAILABLE"); }
    }

    public float[] embed(EmbeddingSettings settings, String text) {
        if (text == null || text.isBlank() || text.length() > MAX_INPUT_CHARACTERS)
            throw failure("EMBEDDING_INPUT_LIMIT");
        return invoke(settings, false, () -> model(settings, false).embed(text).content().vector());
    }

    /**
     * One request for the whole batch. The cached model reuses a single JDK HTTP client, so repeated
     * batches share the TLS/HTTP connection pool instead of rebuilding an SDK model per segment.
     */
    public List<float[]> embedBatch(EmbeddingSettings settings, List<String> texts) {
        if (texts.isEmpty()) return List.of();
        int inputCharacters = 0;
        for (String text : texts) {
            if (text == null || text.isBlank()) throw failure("EMBEDDING_INPUT_LIMIT");
            inputCharacters = Math.max(inputCharacters, text.length());
        }
        if (inputCharacters > MAX_INPUT_CHARACTERS) throw failure("EMBEDDING_INPUT_LIMIT");
        return invoke(settings, false, () -> {
            var segments = texts.stream().map(TextSegment::from).toList();
            return model(settings, false).embedAll(segments).content().stream()
                    .map(Embedding::vector).toList();
        });
    }

    public float[] embedQuery(EmbeddingSettings settings, String text) {
        return invoke(settings, true, () -> model(settings, true).embed(text).content().vector());
    }

    private <T> T invoke(EmbeddingSettings settings, boolean query, java.util.function.Supplier<T> call) {
        if (Thread.currentThread().isInterrupted()) throw failure("EMBEDDING_INTERRUPTED");
        if (!configured()) throw failure("EMBEDDING_NOT_CONFIGURED");
        Semaphore permits = query ? queryPermits : indexPermits;
        if (!permits.tryAcquire()) throw failure("EMBEDDING_BUSY");
        try {
            return call.get();
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) throw failure("EMBEDDING_INTERRUPTED");
            if (failure instanceof BusinessException business) throw business;
            // Provider errors may include request bodies, endpoints or credentials. Never propagate
            // their messages/causes.
            throw failure("EMBEDDING_PROVIDER_FAILED");
        } finally { permits.release(); }
    }

    private EmbeddingModel model(EmbeddingSettings settings, boolean query) {
        var key = new ModelKey(settings.model(), settings.dimensions());
        return (query ? queryModelCache : indexModelCache)
                .computeIfAbsent(
                        key,
                        ignored ->
                                (query ? queryModels : models)
                                        .apply(settings));
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "Embedding不可用或请求失败；未降级为伪造向量结果", HttpStatus.BAD_GATEWAY);
    }
}
