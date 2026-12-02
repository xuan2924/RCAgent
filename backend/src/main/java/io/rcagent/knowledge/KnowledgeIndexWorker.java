package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Background indexing in fixed 64-entry batches. Pending means "no vector for this entry version
 * under the current configuration version"; there is no per-entry execution ledger.
 */
@Component
public class KnowledgeIndexWorker {
    static final int BATCH_SIZE = 64;
    private static final Duration RETRY_BASE = Duration.ofSeconds(5);
    private static final Duration RETRY_MAX = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexWorker.class);

    public record State(boolean running, String lastErrorCode, int lastBatchSize, int lastPublished,
                        int lastFailed, Instant lastRunAt) {
        static State idle() { return new State(false, null, 0, 0, 0, null); }
    }

    private record Failure(long entryVersion, int attempts, Instant retryAt) {}

    private final EmbeddingMapper mapper;
    private final KnowledgeMapper knowledge;
    private final EmbeddingProvider provider;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Map<UUID, Failure> failures = new ConcurrentHashMap<>();
    private volatile long observedConfigurationVersion = -1;
    private volatile State state = State.idle();

    @Autowired
    public KnowledgeIndexWorker(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                                PlatformTransactionManager transactionManager) {
        this(mapper, knowledge, provider, transactionManager, Clock.systemUTC());
    }

    KnowledgeIndexWorker(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                         PlatformTransactionManager transactionManager, Clock clock) {
        this.mapper = mapper;
        this.knowledge = knowledge;
        this.provider = provider;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setTimeout(5);
        this.clock = clock;
    }

    public State state() { return state; }

    @Scheduled(fixedDelayString = "${rcagent.knowledge.index-poll-millis:5000}", scheduler = "knowledgeIndexScheduler")
    public void tick() { run(clock.instant()); }

    void run(Instant now) {
        if (!running.compareAndSet(false, true)) return;
        state = new State(true, null, 0, 0, 0, now);
        try {
            var settings = mapper.settings();
            if (!settings.enabled() || !provider.configured()
                    || !settings.providerIdentity().equals(provider.identity())) {
                state = new State(false, null, 0, 0, 0, now);
                return;
            }
            long version = settings.version();
            // Configuration changes invalidate all vectors; stale failure backoff must not delay the rebuild.
            if (observedConfigurationVersion != version) {
                failures.clear();
                observedConfigurationVersion = version;
            }
            var batch = knowledge.pendingBatch(version, BATCH_SIZE).stream()
                    .filter(row -> retryDue(row, now)).toList();
            int published = 0, failed = 0;
            String error = null;
            for (var row : batch) {
                if (Thread.currentThread().isInterrupted()) {
                    error = "EMBEDDING_INTERRUPTED";
                    break;
                }
                try {
                    if (index(row, settings, now)) published++;
                } catch (RuntimeException failure) {
                    failed++;
                    error = code(failure);
                    defer(row, now);
                }
            }
            state = new State(false, error, batch.size(), published, failed, now);
        } catch (RuntimeException failure) {
            // Configuration/database availability is reported through status; the next tick retries.
            log.warn("Knowledge indexing deferred ({})", failure.getClass().getSimpleName());
            state = new State(false, code(failure), 0, 0, 0, now);
        } finally {
            running.set(false);
        }
    }

    private boolean index(KnowledgeMapper.Row row, EmbeddingSettings settings, Instant now) {
        float[] embedding = provider.embed(settings, String.join("\n", row.title(), row.content(), row.source()));
        if (Thread.currentThread().isInterrupted()) {
            defer(row, now, "EMBEDDING_INTERRUPTED");
            return false;
        }
        String vector = EmbeddingVector.literal(embedding, EmbeddingVector.DIMENSIONS);
        boolean published = Boolean.TRUE.equals(transactions.execute(status -> {
            // Lock order is configuration -> entry -> vector, shared with configuration changes.
            mapper.lockConfiguration();
            var current = mapper.settings();
            if (!current.enabled() || current.version() != settings.version()
                    || !current.providerIdentity().equals(provider.identity())) return false;
            var latest = knowledge.lockEntry(row.id());
            if (latest.isEmpty() || latest.get().version() != row.version()) return false;
            mapper.publish(new EmbeddingMapper.Job(row.id(), row.version(), current.version(),
                    row.title(), row.content(), row.source()), vector);
            return true;
        }));
        if (published) failures.remove(row.id());
        else defer(row, now, "EMBEDDING_STALE");
        return published;
    }

    private boolean retryDue(KnowledgeMapper.Row row, Instant now) {
        var failure = failures.get(row.id());
        return failure == null || failure.entryVersion() != row.version() || !now.isBefore(failure.retryAt());
    }

    private void defer(KnowledgeMapper.Row row, Instant now) {
        var previous = failures.get(row.id());
        int attempts = previous == null || previous.entryVersion() != row.version() ? 1 : previous.attempts() + 1;
        long seconds = Math.min(RETRY_MAX.toSeconds(), RETRY_BASE.toSeconds() << Math.min(attempts - 1, 8));
        failures.put(row.id(), new Failure(row.version(), attempts, now.plusSeconds(seconds)));
    }

    private void defer(KnowledgeMapper.Row row, Instant now, String code) {
        defer(row, now);
        state = new State(false, code, 0, 0, 0, now);
    }

    private static String code(RuntimeException failure) {
        return failure instanceof BusinessException business ? business.code() : "EMBEDDING_GENERATION_FAILED";
    }
}
