package io.rcagent.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Worker claiming, batch publication, version fencing and dead-letter deferral without a database. */
class KnowledgeIndexWorkerTest {
    final EmbeddingMapper mapper = mock(EmbeddingMapper.class);
    final KnowledgeMapper knowledge = mock(KnowledgeMapper.class);
    final EmbeddingProvider provider = mock(EmbeddingProvider.class);
    final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    final KnowledgeIndexWorker worker = new KnowledgeIndexWorker(mapper, knowledge, provider, transactions,
            Clock.fixed(now, ZoneOffset.UTC));
    final EmbeddingSettings settings = new EmbeddingSettings(1, true, "test", 1536, 0.2, "provider");
    final UUID entry = new UUID(0, 1);
    final UUID chunk = new UUID(1, 1);
    final EmbeddingMapper.ChunkJob job =
            new EmbeddingMapper.ChunkJob(chunk, entry, 1, 0, "连接池手册 > 排查", "连接池等待超时");

    @BeforeEach void setup() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(provider.embedBatch(any(), anyList())).thenReturn(List.of(vector()));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(entry, 1)));
        when(knowledge.lockChunk(chunk)).thenReturn(Optional.of(chunkRow(chunk, entry, 1)));
        when(mapper.claimPending(eq(1L), eq(24), any(), anyInt())).thenReturn(List.of(job), List.of());
        when(mapper.totalChunks()).thenReturn(1L);
        when(mapper.readyChunks(1)).thenReturn(1L);
    }

    KnowledgeMapper.Row row(UUID id, long version) {
        return new KnowledgeMapper.Row(id, "标题-" + id, "连接池耗尽内容 " + id, "runbook", version,
                null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH);
    }

    KnowledgeMapper.ChunkRow chunkRow(UUID id, UUID entryId, long version) {
        return new KnowledgeMapper.ChunkRow(id, entryId, version, 0, "连接池手册 > 排查",
                "连接池等待超时", "标题", "runbook", null, null);
    }

    static float[] vector() {
        float[] values = new float[1536];
        values[0] = 1;
        return values;
    }

    @Test void claimsABoundedBatchEmbedsItOnceAndPublishesEveryChunk() {
        worker.tick();

        verify(mapper, times(2)).claimPending(eq(1L), eq(24), any(), anyInt());
        verify(provider, times(1)).embedBatch(eq(settings), anyList());
        verify(mapper).publish(job, 1, 1536, EmbeddingVector.literal(vector(), 1536));
        verify(mapper).clearClaim(chunk);
        verify(mapper).deleteOlderVersions(1);
        assertThat(worker.state().lastBatchSize()).isEqualTo(1);
        assertThat(worker.state().lastPublished()).isEqualTo(1);
        assertThat(worker.state().lastFailed()).isZero();
    }

    @Test void skipsDisabledOrUnavailableEmbeddingWithoutClaimingEntries() {
        when(mapper.settings()).thenReturn(new EmbeddingSettings(1, false, "test", 1536, 0.2, "provider"));
        worker.tick();
        verifyNoInteractions(knowledge);
        verify(provider, never()).embedBatch(any(), anyList());
        verify(mapper, never()).claimPending(anyLong(), anyInt(), any(), anyInt());

        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(false);
        worker.tick();
        verifyNoInteractions(knowledge);
        verify(provider, never()).embedBatch(any(), anyList());
    }

    @Test void failedBatchIsDeferredWithAnAttemptLedgerInsteadOfRetryingForever() {
        when(provider.embedBatch(any(), anyList()))
                .thenThrow(new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY));
        // Isolation retries each segment individually; a provider outage fails all of them.
        when(provider.embed(any(), any()))
                .thenThrow(new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY));

        worker.tick();

        verify(mapper).recordFailure(eq(chunk), eq("EMBEDDING_PROVIDER_FAILED"), eq(5), anyInt());
        verify(mapper, never()).publish(any(), anyLong(), anyInt(), anyString());
        verify(mapper, never()).clearClaim(any());
        assertThat(worker.state().lastFailed()).isEqualTo(1);
        assertThat(worker.state().lastErrorCode()).isEqualTo("EMBEDDING_PROVIDER_FAILED");
    }

    @Test void batchFailureIsolatesOnePoisonedChunkAndPublishesHealthySiblings() {
        var poisoned = new EmbeddingMapper.ChunkJob(new UUID(1, 2), entry, 1, 1,
                "连接池手册 > 排查", "POISONED_SEGMENT");
        when(mapper.claimPending(eq(1L), eq(24), any(), anyInt()))
                .thenReturn(List.of(job, poisoned), List.of());
        when(provider.embedBatch(any(), anyList()))
                .thenThrow(new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY));
        when(provider.embed(eq(settings), contains("连接池等待超时"))).thenReturn(vector());
        when(provider.embed(eq(settings), contains("POISONED_SEGMENT")))
                .thenThrow(new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY));

        worker.tick();

        verify(mapper).publish(job, 1, 1536, EmbeddingVector.literal(vector(), 1536));
        verify(mapper).clearClaim(chunk);
        verify(mapper).recordFailure(eq(poisoned.id()), eq("EMBEDDING_PROVIDER_FAILED"), eq(5), anyInt());
        assertThat(worker.state().lastPublished()).isEqualTo(1);
        assertThat(worker.state().lastFailed()).isEqualTo(1);
    }

    @Test void configurationChangeDuringInferenceDiscardsTheStaleVector() {
        when(mapper.settings()).thenReturn(settings,
                new EmbeddingSettings(2, true, "next", 1536, 0.2, "provider"));

        worker.tick();

        verify(mapper, never()).publish(any(), anyLong(), anyInt(), anyString());
        verify(mapper).clearClaim(chunk);
    }

    @Test void entryVersionChangeDuringInferenceDiscardsTheStaleVector() {
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(entry, 2)));

        worker.tick();

        verify(mapper, never()).publish(any(), anyLong(), anyInt(), anyString());
        verify(mapper).clearClaim(chunk);
    }

    @Test void overlappingTicksDoNotPayForTheSameBatchTwice() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.embedBatch(any(), anyList())).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(vector());
        });
        var first = new Thread(worker::tick);
        first.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        var returned = new CountDownLatch(1);
        var overlapping = new Thread(() -> { worker.tick(); returned.countDown(); });
        overlapping.start();
        assertThat(returned.await(2, TimeUnit.SECONDS)).isTrue();
        verify(provider, times(1)).embedBatch(any(), anyList());
        release.countDown();
        first.join(5000);
        overlapping.join(5000);
        verify(provider, times(1)).embedBatch(any(), anyList());
    }

    @Test void interruptionClearsTheClaimWithoutPublishingAndKeepsTheFlag() {
        when(provider.embedBatch(any(), anyList())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            throw new BusinessException("EMBEDDING_INTERRUPTED", "cancelled", HttpStatus.BAD_GATEWAY);
        });
        try {
            worker.tick();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(mapper, never()).publish(any(), anyLong(), anyInt(), anyString());
            verify(mapper).clearClaim(chunk);
        } finally {
            Thread.interrupted();
        }
    }

    @Test void deadLettersSurviveRestartsButResetOnAConfigurationVersionChange() {
        worker.tick();
        verify(mapper, never()).resetFailed();

        when(mapper.settings()).thenReturn(new EmbeddingSettings(2, true, "next", 1024, 0.2, "provider"));
        worker.tick();
        verify(mapper, times(1)).resetFailed();
    }
}
