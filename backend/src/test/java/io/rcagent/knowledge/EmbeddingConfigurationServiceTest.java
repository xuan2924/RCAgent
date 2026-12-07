package io.rcagent.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EmbeddingConfigurationServiceTest {
    final EmbeddingMapper mapper = mock(EmbeddingMapper.class);
    final EmbeddingProvider provider = mock(EmbeddingProvider.class);
    final KnowledgeIndexWorker worker = mock(KnowledgeIndexWorker.class);
    final EmbeddingConfigurationService configuration = new EmbeddingConfigurationService(mapper, provider, worker);
    final EmbeddingSettings settings = new EmbeddingSettings(1, true, "test", 1536, 0.2, "provider");

    @BeforeEach void setup() {
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(worker.state()).thenReturn(new KnowledgeIndexWorker.State(false, null, 64, 60, 0, Instant.EPOCH));
    }

    @Test void statusUsesChunkCountsAndReportsWorkerBatchState() {
        when(mapper.totalChunks()).thenReturn(70L);
        when(mapper.readyChunks(1)).thenReturn(64L);

        var status = configuration.status();

        assertThat(status.counts()).isEqualTo(new EmbeddingConfigurationService.EmbeddingCounts(70, 64, 6));
        assertThat(status.indexer().lastBatchSize()).isEqualTo(64);
        assertThat(status.indexer().lastPublished()).isEqualTo(60);
        assertThat(status.providerMatches()).isTrue();
    }

    @Test void configurationRequiresConsentAndKeepsOldVectorsDuringASpaceChange() {
        assertThatThrownBy(() -> configuration.configure(
                new EmbeddingConfigurationService.EmbeddingUpdate(1, true, "new", 1536, 0.2, false), "admin"))
                .extracting("code").isEqualTo("EMBEDDING_CONFIRMATION_REQUIRED");
        verify(mapper, never()).configure(any(), any());
        when(mapper.configure(any(), eq("admin"))).thenReturn(1);

        // Changing only threshold / enabled preserves existing vectors under the new configuration version.
        configuration.configure(new EmbeddingConfigurationService.EmbeddingUpdate(1, true, "test", 1536, 0.45, true), "admin");
        verify(mapper).carryForwardVectors(1, 2);
        verify(mapper, never()).deleteOlderVersions(anyLong());

        // A new space is blue/green: old vectors stay online until the replacement is complete.
        configuration.configure(new EmbeddingConfigurationService.EmbeddingUpdate(2, true, "next", 1024, 0.2, true), "admin");
        verify(mapper, never()).carryForwardVectors(2, 3);
        verify(mapper, never()).deleteOlderVersions(anyLong());
        verify(mapper).audit(3, "CONFIGURE_REINDEX", "admin");
    }

    @Test void unsupportedDimensionsAndUnconfiguredProviderAreRejectedBeforeWritingConfiguration() {
        when(provider.configured()).thenReturn(false);
        assertThatThrownBy(() -> configuration.configure(
                new EmbeddingConfigurationService.EmbeddingUpdate(1, true, "test", 1536, 0.2, true), "admin"))
                .extracting("code").isEqualTo("EMBEDDING_NOT_CONFIGURED");
        when(provider.configured()).thenReturn(true);
        assertThatThrownBy(() -> configuration.configure(
                new EmbeddingConfigurationService.EmbeddingUpdate(1, true, "test", 2048, 0.2, true), "admin"))
                .extracting("code").isEqualTo("EMBEDDING_INPUT_INVALID");
        verify(mapper, never()).configure(any(), any());
    }
}
