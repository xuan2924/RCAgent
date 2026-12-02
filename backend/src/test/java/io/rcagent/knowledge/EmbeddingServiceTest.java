package io.rcagent.knowledge;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmbeddingServiceTest {
    final EmbeddingMapper mapper = mock(EmbeddingMapper.class);
    final KnowledgeMapper knowledge = mock(KnowledgeMapper.class);
    final EmbeddingProvider provider = mock(EmbeddingProvider.class);
    final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    final EmbeddingConfigurationService configuration = new EmbeddingConfigurationService(mapper, knowledge, provider);
    final EmbeddingIndexService indexing = new EmbeddingIndexService(mapper, knowledge, provider, configuration, transactions);
    final EmbeddingSettings settings = new EmbeddingSettings(1, true, "test", 2, 0.2, "provider");
    final UUID entry = UUID.randomUUID();
    final UUID requestId = UUID.randomUUID();
    final AtomicReference<EmbeddingMapper.Request> saved = new AtomicReference<>();

    KnowledgeMapper.Row row(long version) {
        return new KnowledgeMapper.Row(entry, "title", "content", "source", version, null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH);
    }

    @BeforeEach void setup() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(provider.embed(any(), any())).thenReturn(new float[]{1, 0});
        when(knowledge.nextPending(1)).thenReturn(Optional.of(new KnowledgeMapper.Version(entry, 3)));
        when(knowledge.versions()).thenReturn(List.of(new KnowledgeMapper.Version(entry, 3)));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(3)));
        when(mapper.request(requestId)).thenAnswer(call -> Optional.ofNullable(saved.get()));
        when(mapper.lockRequest(requestId)).thenAnswer(call -> Optional.ofNullable(saved.get()));
        doAnswer(call -> {
            EmbeddingMapper.Job job = call.getArgument(2);
            saved.set(new EmbeddingMapper.Request(requestId, 1, "RUNNING", job == null ? null : job.entryId(), job == null ? null : job.entryVersion(), false));
            return null;
        }).when(mapper).insertRequest(eq(requestId), eq(1L), any(), eq("admin"));
        when(mapper.finishRequest(eq(requestId), anyString(), any())).thenAnswer(call -> {
            var previous = saved.get();
            saved.set(new EmbeddingMapper.Request(requestId, 1, call.getArgument(1), previous.entryId(), previous.entryVersion(), false));
            return 1;
        });
    }

    @Test void publishesAndTerminatesAtomicallyThenReplaysWithoutAnotherPaidCall() {
        when(provider.embed(any(), any())).thenAnswer(call -> {
            assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("RUNNING");
            return new float[]{1, 0};
        });
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("READY");
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("READY");
        var restarted = new EmbeddingIndexService(mapper, knowledge, provider, configuration, transactions);
        assertThat(restarted.indexNext(1, true, "admin", requestId).state()).isEqualTo("READY");
        verify(provider, times(1)).embed(any(), any());
        var order = inOrder(mapper, knowledge, transactions);
        order.verify(mapper).lockRequest(requestId);
        order.verify(knowledge).lockEntry(entry);
        order.verify(mapper).publish(new EmbeddingMapper.Job(entry, 3, 1, "title", "content", "source"), "[1.0,0.0]");
        order.verify(mapper).finishRequest(requestId, "READY", null);
        order.verify(transactions).commit(any());
        assertThatThrownBy(() -> restarted.indexNext(2, true, "admin", requestId)).extracting("code").isEqualTo("EMBEDDING_REQUEST_CONFLICT");
    }

    @Test void requestLookupIsReadOnlyIncludingWhenMissing() {
        assertThatThrownBy(() -> indexing.request(requestId)).extracting("code").isEqualTo("EMBEDDING_REQUEST_NOT_FOUND");
        saved.set(new EmbeddingMapper.Request(requestId, 1, "FAILED", entry, 3L, false));
        assertThat(indexing.request(requestId)).isEqualTo(new EmbeddingIndexService.IndexResult("FAILED", entry));
        verify(mapper, times(2)).request(requestId);
        verifyNoMoreInteractions(mapper);
        verifyNoInteractions(provider, transactions);
    }

    @Test void zeroRowFinalizationRollsBackVectorPublication() {
        doReturn(0).when(mapper).finishRequest(requestId, "READY", null);
        assertThatThrownBy(() -> indexing.indexNext(1, true, "admin", requestId)).extracting("code").isEqualTo("EMBEDDING_RETRY_REQUIRED");
        verify(mapper).publish(any(), any());
        verify(transactions).rollback(any());
        verify(transactions, times(1)).commit(any());
    }

    @Test void recoveryAndTimeoutBothFenceLateResponses() {
        for (String state : List.of("RUNNING", "UNCERTAIN")) {
            saved.set(null);
            doAnswer(call -> {
                saved.set(new EmbeddingMapper.Request(requestId, 1, state, entry, 3L, true));
                return new float[]{1, 0};
            }).when(provider).embed(any(), any());
            assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("UNCERTAIN");
        }
        verify(mapper, never()).publish(any(), any());
    }

    @Test void updatesDeletionAndConfigurationChangesMakeInFlightResultStale() {
        when(provider.embed(any(), any())).thenAnswer(call -> {
            when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(4)));
            return new float[]{1, 0};
        });
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("STALE");
        saved.set(null);
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(3)));
        doAnswer(call -> {
            when(knowledge.lockEntry(entry)).thenReturn(Optional.empty());
            return new float[]{1, 0};
        }).when(provider).embed(any(), any());
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("STALE");
        saved.set(null);
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(3)));
        doAnswer(call -> {
            when(mapper.settings()).thenReturn(new EmbeddingSettings(2, true, "next", 2, 0.2, "provider"));
            return new float[]{1, 0};
        }).when(provider).embed(any(), any());
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("STALE");
        verify(mapper, never()).publish(any(), any());
    }

    @Test void activeRequestBlocksAllNewRequestsEvenWhenExpiredUntilExplicitRecovery() {
        for (boolean expired : List.of(false, true)) {
            when(mapper.activeRequest()).thenReturn(Optional.of(new EmbeddingMapper.Request(UUID.randomUUID(), 1, "RUNNING", entry, 3L, expired)));
            assertThatThrownBy(() -> indexing.indexNext(1, true, "admin", requestId)).extracting("code")
                .isEqualTo(expired ? "EMBEDDING_RETRY_REQUIRED" : "EMBEDDING_BUSY");
            if (!expired) assertThatThrownBy(() -> configuration.retryFailed(1, true, "admin")).extracting("code").isEqualTo("EMBEDDING_BUSY");
        }
        configuration.retryFailed(1, true, "admin");
        verify(mapper).recoverRequests();
        verify(mapper).releaseFailed(1);
        verify(provider, never()).embed(any(), any());
    }

    @Test void failureIsDurableSanitizedAndDoesNotPublish() {
        when(provider.embed(any(), any())).thenThrow(new IllegalStateException("provider-secret"));
        assertThatThrownBy(() -> indexing.indexNext(1, true, "admin", requestId)).hasMessageNotContaining("provider-secret").hasNoCause();
        assertThat(saved.get().state()).isEqualTo("FAILED");
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("FAILED");
        verify(mapper, never()).publish(any(), any());
    }

    @Test void noPendingIsDurableAndDoesNotCallProvider() {
        when(knowledge.nextPending(1)).thenReturn(Optional.empty());
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("NO_PENDING");
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("NO_PENDING");
        verify(provider, never()).embed(any(), any());
    }

    @Test void candidateDeletedDuringAdmissionIsStaleRatherThanAnEmptyLibrary() {
        when(knowledge.lockEntry(entry)).thenReturn(Optional.empty());
        assertThat(indexing.indexNext(1, true, "admin", requestId).state()).isEqualTo("STALE");
        assertThat(saved.get().entryId()).isEqualTo(entry);
        verify(provider, never()).embed(any(), any());
    }

    @Test void configurationRequiresConsentAndInvalidatesOnlyWhenVectorSpaceChanges() {
        assertThatThrownBy(() -> configuration.configure(new EmbeddingConfigurationService.Update(1, true, "new", 2, 0.2, false), "admin"));
        verify(mapper, never()).configure(any(), any());
        when(mapper.configure(any(), eq("admin"))).thenReturn(1);
        // Changing only threshold / enabled preserves existing vectors under the new configuration version.
        configuration.configure(new EmbeddingConfigurationService.Update(1, true, "test", 2, 0.45, true), "admin");
        verify(mapper).carryForwardVectors(1, 2);
        verify(mapper, never()).invalidateAll(anyLong());
        // Changing model / dimensions / provider invalidates published vectors.
        configuration.configure(new EmbeddingConfigurationService.Update(1, true, "new", 2, 0.2, true), "admin");
        verify(mapper).invalidateAll(2);
    }

    @Test void interruptionCannotPublish() {
        when(provider.embed(any(), any())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return new float[]{1, 0};
        });
        try {
            assertThatThrownBy(() -> indexing.indexNext(1, true, "admin", requestId)).extracting("code").isEqualTo("EMBEDDING_INTERRUPTED");
            assertThat(saved.get().state()).isEqualTo("UNCERTAIN");
        } finally {
            Thread.interrupted();
        }
        verify(mapper, never()).publish(any(), any());
    }

    @Test void invalidVectorsAreRejectedAndExtremeMagnitudesNormalize() {
        for (float[] invalid : List.of(new float[]{1}, new float[]{Float.NaN, 1}, new float[]{Float.POSITIVE_INFINITY, 1}, new float[]{0, 0})) {
            assertThatThrownBy(() -> EmbeddingIndexService.vector(invalid, 2));
        }
        assertThat(EmbeddingIndexService.vector(new float[]{Float.MAX_VALUE, 0}, 2)).isEqualTo("[1.0,0.0]");
        assertThat(EmbeddingIndexService.vector(new float[]{Float.MIN_VALUE, 0}, 2)).isEqualTo("[1.0,0.0]");
    }
}
