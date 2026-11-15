CREATE DATABASE IF NOT EXISTS rcagent;
CREATE TABLE IF NOT EXISTS rcagent.metrics (
    eventId UUID,
    timestampMillis Int64,
    observedAt DateTime64(3,'UTC') MATERIALIZED fromUnixTimestamp64Milli(timestampMillis),
    service LowCardinality(String),
    instance String,
    name LowCardinality(String),
    kind LowCardinality(String),
    unit LowCardinality(String),
    labelsJson String,
    value Float64,
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3)
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMM(observedAt)
ORDER BY (service,name,kind,unit,instance,labelsJson,timestampMillis,eventId)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE;
