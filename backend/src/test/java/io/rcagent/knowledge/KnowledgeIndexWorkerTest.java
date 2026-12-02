package io.rcagent.knowledge;

import static org.assertj.core.api.Assertions.*;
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

/** Worker batches, failure backoff and stale-publication fencing without a durable request ledger. */
class KnowledgeIndexWorkerTest {
    final EmbeddingMapper mapper = mock(EmbeddingMapper.class);
    final KnowledgeMapper knowledge = mock(KnowledgeMapper.class);
    final EmbeddingProvider provider = mock(EmbeddingProvider.class);
    final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    final KnowledgeIndexWorker worker = new KnowledgeIndexWorker(mapper, knowledge, provider, transactions,
            Clock.fixed(now, ZoneOffset.UTC));
    final EmbeddingSettings settings = new EmbeddingSettings(1, true, "test", 1536, 0.2, "provider");

    @BeforeEach void setup() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(true);
        when(provider.identity()).thenReturn("provider");
        when(provider.embed(any(), any())).thenReturn(vector());
    }

    KnowledgeMapper.Row row(UUID id, long version) {
        return new KnowledgeMapper.Row(id, "标题-" + id, "连接池耗尽内容 " + id, "runbook", version,
                null, null, "admin", "admin", Instant.EPOCH, Instant.EPOCH);
    }

    static float[] vector() {
        float[] values = new float[1536];
        values[0] = 1;
        return values;
    }

    @Test void indexesAtMostSixtyFourPendingEntriesPerBatch() {
        List<KnowledgeMapper.Row> rows = java.util.stream.IntStream.range(0, 64)
                .mapToObj(index -> row(new UUID(0, index + 1), 1)).toList();
        when(knowledge.pendingBatch(1, 64)).thenReturn(rows);
        rows.forEach(current -> when(knowledge.lockEntry(current.id())).thenReturn(Optional.of(current)));

        worker.tick();

        verify(knowledge).pendingBatch(1, 64);
        verify(mapper, times(64)).publish(any(EmbeddingMapper.Job.class), eq(EmbeddingVector.literal(vector(), 1536)));
        verify(provider, times(64)).embed(eq(settings), anyString());
        assertThat(worker.state().lastBatchSize()).isEqualTo(64);
        assertThat(worker.state().lastPublished()).isEqualTo(64);
    }

    @Test void skipsDisabledOrUnavailableEmbeddingWithoutTouchingEntries() {
        when(mapper.settings()).thenReturn(new EmbeddingSettings(1, false, "test", 1536, 0.2, "provider"));
        worker.tick();
        verifyNoInteractions(knowledge);
        verify(provider, never()).embed(any(), any());
        verify(mapper, never()).publish(any(), any());

        when(mapper.settings()).thenReturn(settings);
        when(provider.configured()).thenReturn(false);
        worker.tick();
        verifyNoInteractions(knowledge);
        verify(provider, never()).embed(any(), any());
    }

    @Test void failedEntriesBackOffAndAreRetriedAfterTheDelay() {
        UUID failed = new UUID(0, 1), healthy = new UUID(0, 2);
        var failedRow = row(failed, 1);
        var healthyRow = row(healthy, 1);
        when(knowledge.pendingBatch(1, 64))
                .thenReturn(List.of(failedRow, healthyRow), List.of(failedRow), List.of(failedRow));
        when(knowledge.lockEntry(failed)).thenReturn(Optional.of(failedRow));
        when(knowledge.lockEntry(healthy)).thenReturn(Optional.of(healthyRow));
        when(provider.embed(any(), any()))
                .thenThrow(new BusinessException("EMBEDDING_PROVIDER_FAILED", "sanitized", HttpStatus.BAD_GATEWAY))
                .thenReturn(vector())
                .thenReturn(vector());

        worker.tick();

        verify(mapper, times(1)).publish(any(), any());
        verify(provider, times(2)).embed(any(), any());
        assertThat(worker.state().lastFailed()).isEqualTo(1);
        assertThat(worker.state().lastErrorCode()).isEqualTo("EMBEDDING_PROVIDER_FAILED");

        worker.run(now.plusSeconds(1));
        verify(provider, times(2)).embed(any(), any());

        worker.run(now.plusSeconds(6));
        verify(provider, times(3)).embed(any(), any());
        verify(mapper, times(2)).publish(any(), any());
        assertThat(worker.state().lastPublished()).isEqualTo(1);
    }

    @Test void configurationChangeDuringInferenceDiscardsTheStaleVector() {
        UUID entry = new UUID(0, 1);
        var current = row(entry, 1);
        when(knowledge.pendingBatch(1, 64)).thenReturn(List.of(current));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(current));
        when(provider.embed(any(), any())).thenAnswer(call -> {
            when(mapper.settings()).thenReturn(new EmbeddingSettings(2, true, "next", 1536, 0.2, "provider"));
            return vector();
        });

        worker.tick();

        verify(mapper, never()).publish(any(), any());
        assertThat(worker.state().lastRunAt()).isEqualTo(now);
    }

    @Test void entryVersionChangeDuringInferenceDiscardsTheStaleVector() {
        UUID entry = new UUID(0, 1);
        var current = row(entry, 1);
        when(knowledge.pendingBatch(1, 64)).thenReturn(List.of(current));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(row(entry, 2)));

        worker.tick();

        verify(mapper, never()).publish(any(), any());
    }

    @Test void overlappingTicksDoNotRunTheSameBatchTwice() throws Exception {
        UUID entry = new UUID(0, 1);
        var current = row(entry, 1);
        when(knowledge.pendingBatch(1, 64)).thenReturn(List.of(current));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(current));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.embed(any(), any())).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return vector();
        });
        var first = new Thread(worker::tick);
        first.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        var returnedWithoutWork = new CountDownLatch(1);
        var overlapping = new Thread(() -> { worker.tick(); returnedWithoutWork.countDown(); });
        overlapping.start();
        // The overlapping tick returns immediately instead of starting another paid batch.
        assertThat(returnedWithoutWork.await(2, TimeUnit.SECONDS)).isTrue();
        verify(provider, times(1)).embed(any(), any());
        release.countDown();
        first.join(5000);
        overlapping.join(5000);
        verify(provider, times(1)).embed(any(), any());
    }

    @Test void interruptionStopsTheBatchWithoutPublishingOrClearingTheFlag() {
        UUID entry = new UUID(0, 1);
        var current = row(entry, 1);
        when(knowledge.pendingBatch(1, 64)).thenReturn(List.of(current));
        when(knowledge.lockEntry(entry)).thenReturn(Optional.of(current));
        when(provider.embed(any(), any())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return vector();
        });
        try {
            worker.tick();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(mapper, never()).publish(any(), any());
        } finally {
            Thread.interrupted();
        }
    }
}
