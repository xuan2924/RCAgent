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
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3),
    -- Trace lookups use the primary key; service/time search uses this projection (queries without FINAL).
    PROJECTION by_service_time (SELECT * ORDER BY service,startNanos)
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMMDD(observedAt)
ORDER BY (traceId,spanId,contentHash)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE
SETTINGS deduplicate_merge_projection_mode='rebuild';
CREATE MATERIALIZED VIEW IF NOT EXISTS rcagent.observation_catalog_1h_spans_mv TO rcagent.observation_catalog_1h AS
SELECT intDiv(startNanos,3600000000000)*3600000 AS hourMillis,'spans' AS signal,service,
       '' AS name,'' AS kind,'' AS unit,CAST([] AS Array(String)) AS labelKeySet
FROM rcagent.spans GROUP BY hourMillis,service;
