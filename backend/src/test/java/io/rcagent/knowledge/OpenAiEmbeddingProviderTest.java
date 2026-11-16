package io.rcagent.knowledge;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.rcagent.common.BusinessException;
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
    @Test void defaultAndUnsafeEndpointsRemainDisabledWithoutAnyModelCall() {
        for(String url:new String[]{"","http://example.invalid/v1","https://user:pass@example.invalid","https://example.invalid?q=secret","https://example.invalid/#secret"}) {
            var provider=new OpenAiEmbeddingProvider(new EmbeddingProperties(url,"key","v1"), ignored -> { throw new AssertionError("must not create a model"); });
            assertThat(provider.configured()).isFalse();
            assertThatThrownBy(() -> provider.embed(settings,"text")).isInstanceOf(BusinessException.class);
        }
    }
}
