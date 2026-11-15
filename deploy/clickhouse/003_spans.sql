CREATE DATABASE IF NOT EXISTS rcagent;
CREATE TABLE IF NOT EXISTS rcagent.spans (
    traceId String,
    spanId String,
    parentSpanId String,
    service LowCardinality(String),
    instance String,
    name String,
    kind LowCardinality(String),
    startNanos Int64,
    endNanos Int64,
    observedAt DateTime64(3,'UTC') MATERIALIZED fromUnixTimestamp64Nano(startNanos),
    status LowCardinality(String),
    statusMessage String,
    attributesJson String,
    contentHash FixedString(64),
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3)
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMM(observedAt)
ORDER BY (traceId,spanId,contentHash)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE;
