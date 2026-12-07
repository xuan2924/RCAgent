package io.rcagent.knowledge;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.rcagent.common.BusinessException;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OpenAiEmbeddingProviderTest {
    final EmbeddingSettings settings=new EmbeddingSettings(1,true,"embedding-model",2,0.2,"identity");
    @Test void usesIndependentSdkModelAndNeverLeaksProviderErrors() {
        var model=mock(EmbeddingModel.class);
        var properties=new EmbeddingProperties("https://example.invalid/v1","test-only-secret","v1");
        var provider=new OpenAiEmbeddingProvider(properties, supplied -> { assertThat(supplied).isEqualTo(settings); return model; });
        when(model.embed("text")).thenReturn(Response.from(Embedding.from(new float[]{1,0})));
        assertThat(provider.embed(settings,"text")).containsExactly(1,0);
        when(model.embed("text")).thenThrow(new IllegalStateException("test-only-secret"));
        assertThatThrownBy(() -> provider.embed(settings,"text")).isInstanceOf(BusinessException.class).hasMessageNotContaining("test-only-secret").hasNoCause();
        assertThat(properties.toString()).doesNotContain("test-only-secret","example.invalid");
    }
    @Test void queryUsesIndependentModelAndCannotExtendTheShortHttpBudget() {
        var indexing = mock(EmbeddingModel.class);
        var query = mock(EmbeddingModel.class);
        var provider = new OpenAiEmbeddingProvider(new EmbeddingProperties("https://example.invalid/v1", "test-key", "v1"),
            ignored -> indexing, ignored -> query);
        when(query.embed("pool")).thenReturn(Response.from(Embedding.from(new float[]{1, 0})));
        assertThat(provider.embedQuery(settings, "pool")).containsExactly(1, 0);
        verifyNoInteractions(indexing);
        var transport = new QueryEmbeddingHttp();
        transport.connectTimeout(java.time.Duration.ofSeconds(30));
        transport.readTimeout(java.time.Duration.ofSeconds(30));
        assertThat(transport.connectTimeout()).isEqualTo(java.time.Duration.ofMillis(2500));
        assertThat(transport.readTimeout()).isEqualTo(java.time.Duration.ofMillis(2500));
    }
    @Test void queryTimeoutIsIdentifiableAndInterruptionIsNotAvailabilityFallback() {
        var model = mock(EmbeddingModel.class);
        var provider = new OpenAiEmbeddingProvider(new EmbeddingProperties("https://example.invalid/v1", "test-key", "v1"), ignored -> model);
        when(model.embed("pool")).thenThrow(new BusinessException("EMBEDDING_QUERY_TIMEOUT", "safe", org.springframework.http.HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> provider.embedQuery(settings, "pool")).extracting("code").isEqualTo("EMBEDDING_QUERY_TIMEOUT");
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> provider.embedQuery(settings, "pool")).extracting("code").isEqualTo("EMBEDDING_INTERRUPTED");
        } finally {
            Thread.interrupted();
        }
    }
    @Test void defaultAndUnsafeEndpointsRemainDisabledWithoutAnyModelCall() {
        for(String url:new String[]{"","http://example.invalid/v1","https://user:pass@example.invalid","https://example.invalid?q=secret","https://example.invalid/#secret"}) {
            var provider=new OpenAiEmbeddingProvider(new EmbeddingProperties(url,"key","v1"), ignored -> { throw new AssertionError("must not create a model"); });
            assertThat(provider.configured()).isFalse();
            assertThatThrownBy(() -> provider.embed(settings,"text")).isInstanceOf(BusinessException.class);
        }
    }

    @Test void insecurePrivateEndpointsRequireExplicitOptIn() {
        var properties = new EmbeddingProperties("http://embedding.internal:8080/v1", "test-key", "v1", true, 4, 2);
        var model = mock(EmbeddingModel.class);
        var provider = new OpenAiEmbeddingProvider(properties, ignored -> model);
        assertThat(provider.configured()).isTrue();
        var transport = new QueryEmbeddingHttp();
        assertThat(transport.build()).isNotNull();
    }

    @Test void batchEmbeddingSendsOneRequestAndReusesTheCachedModelAndItsConnectionPool() {
        var model = mock(EmbeddingModel.class);
        var factoryCalls = new java.util.concurrent.atomic.AtomicInteger();
        var provider = new OpenAiEmbeddingProvider(
                new EmbeddingProperties("https://example.invalid/v1", "test-key", "v1"),
                ignored -> { factoryCalls.incrementAndGet(); return model; });
        when(model.embedAll(anyList())).thenReturn(Response.from(List.of(
                Embedding.from(new float[]{1, 0}), Embedding.from(new float[]{0, 1}))));

        assertThat(provider.embedBatch(settings, List.of("连接池", "超时"))).hasSize(2);
        assertThat(provider.embedBatch(settings, List.of("等待", "慢SQL"))).hasSize(2);

        verify(model, times(2)).embedAll(anyList());
        assertThat(factoryCalls).as("one model instance owns one reusable HttpClient").hasValue(1);
    }
}
