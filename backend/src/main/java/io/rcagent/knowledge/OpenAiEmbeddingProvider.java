package io.rcagent.knowledge;

import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import io.rcagent.common.BoundedModelHttp;
import io.rcagent.common.BusinessException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(EmbeddingProperties.class)
public final class OpenAiEmbeddingProvider implements EmbeddingProvider {
    private final EmbeddingProperties properties;
    private final Semaphore requests = new Semaphore(2);
    private final Function<EmbeddingSettings, EmbeddingModel> models;
    private final Function<EmbeddingSettings, EmbeddingModel> queryModels;
    @Autowired
    public OpenAiEmbeddingProvider(EmbeddingProperties properties) {
        this(properties, settings -> OpenAiEmbeddingModel.builder().baseUrl(properties.baseUrl()).apiKey(properties.apiKey())
            .modelName(settings.model()).dimensions(settings.dimensions()).maxRetries(0).maxSegmentsPerBatch(1)
            .timeout(Duration.ofSeconds(30)).httpClientBuilder(new BoundedModelHttp())
            .logRequests(false).logResponses(false).build(),
            settings -> OpenAiEmbeddingModel.builder().baseUrl(properties.baseUrl()).apiKey(properties.apiKey())
                .modelName(settings.model()).dimensions(settings.dimensions()).maxRetries(0).maxSegmentsPerBatch(1)
                .timeout(QueryEmbeddingHttp.TIMEOUT).httpClientBuilder(new QueryEmbeddingHttp())
                .logRequests(false).logResponses(false).build());
    }
    OpenAiEmbeddingProvider(EmbeddingProperties properties, Function<EmbeddingSettings, EmbeddingModel> models) {
        this(properties, models, models);
    }
    OpenAiEmbeddingProvider(EmbeddingProperties properties, Function<EmbeddingSettings, EmbeddingModel> models,
                            Function<EmbeddingSettings, EmbeddingModel> queryModels) {
        this.properties = properties;
        this.models = models;
        this.queryModels = queryModels;
    }
    public boolean configured() {
        try {
            URI uri = URI.create(properties.baseUrl());
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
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
        return invoke(settings, text, models);
    }
    public float[] embedQuery(EmbeddingSettings settings, String text) {
        return invoke(settings, text, queryModels);
    }
    private float[] invoke(EmbeddingSettings settings, String text, Function<EmbeddingSettings, EmbeddingModel> factory) {
        if (Thread.currentThread().isInterrupted()) throw failure("EMBEDDING_INTERRUPTED");
        if (!configured()) throw failure("EMBEDDING_NOT_CONFIGURED");
        if (text == null || text.isBlank() || text.length() > 22000) throw failure("EMBEDDING_INPUT_LIMIT");
        if (!requests.tryAcquire()) throw failure("EMBEDDING_BUSY");
        try {
            return factory.apply(settings).embed(text).content().vector();
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) throw failure("EMBEDDING_INTERRUPTED");
            if (failure instanceof BusinessException business) throw business;
            // Provider errors may include request bodies, endpoints or credentials. Never propagate their messages/causes.
            throw failure("EMBEDDING_PROVIDER_FAILED");
        } finally { requests.release(); }
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code, "Embedding不可用或请求失败；未降级为伪造向量结果", HttpStatus.BAD_GATEWAY);
    }
}
