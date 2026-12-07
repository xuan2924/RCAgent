package io.rcagent.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Bounded batch, lease and dead-letter policy for the multi-node chunk indexer. */
@ConfigurationProperties("rcagent.knowledge")
public record KnowledgeIndexProperties(
        @DefaultValue("24") int indexBatchSize,
        @DefaultValue("5") int indexMaxAttempts,
        @DefaultValue("60") long indexLeaseSeconds,
        @DefaultValue("5") int indexRetrySeconds) {
    public KnowledgeIndexProperties(int indexBatchSize, int indexMaxAttempts, long indexLeaseSeconds) {
        this(indexBatchSize, indexMaxAttempts, indexLeaseSeconds, 5);
    }

    @ConstructorBinding
    public KnowledgeIndexProperties {
        if (indexBatchSize < 1 || indexBatchSize > 64)
            throw new IllegalArgumentException("Invalid knowledge batch size");
        if (indexMaxAttempts < 1 || indexMaxAttempts > 20)
            throw new IllegalArgumentException("Invalid knowledge max attempts");
        if (indexLeaseSeconds < 5 || indexLeaseSeconds > 600)
            throw new IllegalArgumentException("Invalid knowledge lease");
        if (indexRetrySeconds < 0 || indexRetrySeconds > 60)
            throw new IllegalArgumentException("Invalid knowledge retry delay");
    }
}
