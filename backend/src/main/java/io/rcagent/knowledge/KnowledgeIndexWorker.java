package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Background chunk indexing. A batch is claimed with a short lease under {@code FOR UPDATE SKIP
 * LOCKED}, embedded in one provider request, and published under a configuration/entry-version
 * fence. Lease expiry recovers crashed nodes; repeated failures become a FAILED dead letter instead
 * of consuming provider quota forever.
 */
@Component
public class KnowledgeIndexWorker {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexWorker.class);

    public record State(boolean running, String lastErrorCode, int lastBatchSize, int lastPublished,
                        int lastFailed, Instant lastRunAt) {
        static State idle() { return new State(false, null, 0, 0, 0, null); }
    }

    private final EmbeddingMapper mapper;
    private final KnowledgeMapper knowledge;
    private final EmbeddingProvider provider;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final KnowledgeIndexProperties properties;
    private final UUID workerId = UUID.randomUUID();
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile long observedConfigurationVersion = -1;
    private volatile State state = State.idle();

    @Autowired
    public KnowledgeIndexWorker(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                                PlatformTransactionManager transactionManager) {
        this(mapper, knowledge, provider, transactionManager, new KnowledgeIndexProperties(24, 5, 60),
                Clock.systemUTC());
    }

    KnowledgeIndexWorker(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                         PlatformTransactionManager transactionManager, Clock clock) {
        this(mapper, knowledge, provider, transactionManager, new KnowledgeIndexProperties(24, 5, 60), clock);
    }

    KnowledgeIndexWorker(EmbeddingMapper mapper, KnowledgeMapper knowledge, EmbeddingProvider provider,
                         PlatformTransactionManager transactionManager, KnowledgeIndexProperties properties,
                         Clock clock) {
        this.mapper = mapper;
        this.knowledge = knowledge;
        this.provider = provider;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setTimeout(5);
        this.clock = clock;
        this.properties = properties;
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
            if (observedConfigurationVersion == -1L) {
                // Dead letters survive process restarts; only a new configuration version retries.
                observedConfigurationVersion = version;
            } else if (observedConfigurationVersion != version) {
                // A new space is a new chance for previously poisoned documents.
                mapper.resetFailed();
                observedConfigurationVersion = version;
            }
            int published = 0, failed = 0, lastBatch = 0;
            String error = null;
            while (true) {
                if (Thread.currentThread().isInterrupted()) {
                    error = "EMBEDDING_INTERRUPTED";
                    break;
                }
                var batch =
                        mapper.claimPending(
                                version,
                                properties.indexBatchSize(),
                                workerId,
                                (int) properties.indexLeaseSeconds());
                if (batch.isEmpty()) break;
                lastBatch = batch.size();
                List<float[]> vectors;
                try {
                    vectors =
                            provider.embedBatch(
                                    settings,
                                    batch.stream()
                                            .map(job -> job.headingPath() + "\n" + job.content())
                                            .toList());
                    if (vectors.size() != batch.size())
                        throw new BusinessException(
                                "EMBEDDING_DIMENSION_MISMATCH",
                                "Embedding批量返回数量与请求不一致",
                                org.springframework.http.HttpStatus.BAD_GATEWAY);
                } catch (BusinessException failure) {
                    if ("EMBEDDING_INTERRUPTED".equals(failure.code())) {
                        failed += batch.size();
                        error = failure.code();
                        batch.forEach(job -> mapper.clearClaim(job.id()));
                        break;
                    }
                    // A batch-wide failure may be one poisoned segment. Re-embed individually so
                    // healthy chunks still publish and only the offender accrues attempts.
                    var outcome = indexIndividually(batch, settings, version, failure.code());
                    published += outcome.published();
                    failed += outcome.failed();
                    error = outcome.error();
                    break;
                } catch (RuntimeException failure) {
                    var outcome =
                            indexIndividually(batch, settings, version, "EMBEDDING_PROVIDER_FAILED");
                    published += outcome.published();
                    failed += outcome.failed();
                    error = outcome.error();
                    break;
                }
                for (int index = 0; index < batch.size(); index++) {
                    var job = batch.get(index);
                    try {
                        String vector =
                                EmbeddingVector.literal(vectors.get(index), settings.dimensions());
                        boolean current = publish(job, settings, version, vector);
                        if (current) {
                            published++;
                            mapper.clearClaim(job.id());
                        } else {
                            mapper.clearClaim(job.id());
                        }
                    } catch (BusinessException failure) {
                        failed++;
                        error = failure.code();
                        recordFailure(job, failure.code());
                    }
                }
            }
            if (published > 0 && mapper.totalChunks() == mapper.readyChunks(version)) {
                // Only a fully built replacement space may evict the vectors it supersedes.
                mapper.deleteOlderVersions(version);
            }
            state = new State(false, error, lastBatch, published, failed, now);
        } catch (RuntimeException failure) {
            // Configuration/database availability is reported through status; the next tick retries.
            log.warn("Knowledge indexing deferred ({})", failure.getClass().getSimpleName());
            state = new State(false, code(failure), 0, 0, 0, now);
        } finally {
            running.set(false);
        }
    }

    private record Outcome(int published, int failed, String error) {}

    /** Isolates one poisoned chunk from the rest of its claimed batch. */
    private Outcome indexIndividually(
            List<EmbeddingMapper.ChunkJob> batch,
            EmbeddingSettings settings,
            long version,
            String fallbackError) {
        int published = 0, failed = 0;
        String error = fallbackError;
        for (var job : batch) {
            if (Thread.currentThread().isInterrupted()) {
                error = "EMBEDDING_INTERRUPTED";
                mapper.clearClaim(job.id());
                continue;
            }
            try {
                float[] embedding =
                        provider.embed(settings, job.headingPath() + "\n" + job.content());
                String vector = EmbeddingVector.literal(embedding, settings.dimensions());
                if (publish(job, settings, version, vector)) published++;
                mapper.clearClaim(job.id());
            } catch (BusinessException failure) {
                failed++;
                error = failure.code();
                recordFailure(job, error);
            } catch (RuntimeException failure) {
                failed++;
                error = "EMBEDDING_PROVIDER_FAILED";
                recordFailure(job, error);
            }
        }
        return new Outcome(published, failed, error);
    }

    private boolean publish(
            EmbeddingMapper.ChunkJob job, EmbeddingSettings settings, long version, String vector) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // Lock order is configuration -> entry -> chunk -> vector, shared with writes.
            mapper.lockConfiguration();
            var current = mapper.settings();
            if (!current.enabled() || current.version() != settings.version()
                    || !current.providerIdentity().equals(provider.identity())) return false;
            var latest = knowledge.lockEntry(job.entryId());
            if (latest.isEmpty() || latest.get().version() != job.entryVersion()) return false;
            var chunk = knowledge.lockChunk(job.id());
            if (chunk.isEmpty() || chunk.get().entryVersion() != job.entryVersion()) return false;
            mapper.publish(job, version, settings.dimensions(), vector);
            return true;
        }));
    }

    private void recordFailure(EmbeddingMapper.ChunkJob job, String error) {
        mapper.recordFailure(
                job.id(),
                error,
                properties.indexMaxAttempts(),
                properties.indexRetrySeconds());
    }

    private static String code(RuntimeException failure) {
        return failure instanceof BusinessException business ? business.code() : "EMBEDDING_GENERATION_FAILED";
    }
}
