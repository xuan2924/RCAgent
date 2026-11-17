CREATE DATABASE IF NOT EXISTS rcagent;
CREATE TABLE IF NOT EXISTS rcagent.logs (
    eventId UUID,
    timestampMillis Int64,
    observedAt DateTime64(3,'UTC') MATERIALIZED fromUnixTimestamp64Milli(timestampMillis),
    service LowCardinality(String),
    instance String,
    severity LowCardinality(String),
    message String,
    traceId Nullable(String),
    spanId Nullable(String),
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3),
    INDEX severity_idx severity TYPE set(16) GRANULARITY 1,
    INDEX message_idx message TYPE ngrambf_v1(3, 10000, 3, 0) GRANULARITY 1
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMM(observedAt)
ORDER BY (service,timestampMillis,eventId)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE;
