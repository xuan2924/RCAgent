-- Clean-volume DDL: docker-entrypoint-initdb.d runs only on an empty volume; recreate the volume to re-run.
-- Daily partitions, 30-day TTL.
CREATE DATABASE IF NOT EXISTS rcagent;
CREATE TABLE IF NOT EXISTS rcagent.logs (
    eventId UUID,
    timestampMillis Int64,
    observedAt DateTime64(3,'UTC') MATERIALIZED fromUnixTimestamp64Milli(timestampMillis),
    service LowCardinality(String),
    instance String,
    severity LowCardinality(String),
    -- Body is indexed on its own; the JSON envelope used to make a keyword search hit the key "body" on every row.
    body String,
    bodyLower String MATERIALIZED lower(body),
    bodyJson String,
    attributesJson String,
    protocolJson String,
    traceId Nullable(String),
    spanId Nullable(String),
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3),
    INDEX severity_idx severity TYPE set(16) GRANULARITY 1,
    INDEX body_idx bodyLower TYPE tokenbf_v1(10240, 3, 0) GRANULARITY 1,
    INDEX trace_idx traceId TYPE bloom_filter(0.01) GRANULARITY 1
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMMDD(observedAt)
ORDER BY (service,timestampMillis,eventId)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE;

-- Hourly observation catalog shared by all signals; replaces raw-table scans in service/metric discovery.
-- Set-valued, so Kafka replay adds no new members. Filled by one view per signal (001/002/003); no POPULATE.
CREATE TABLE IF NOT EXISTS rcagent.observation_catalog_1h (
    hourMillis Int64,
    signal LowCardinality(String),
    service LowCardinality(String),
    name LowCardinality(String),
    kind LowCardinality(String),
    unit LowCardinality(String),
    labelKeySet SimpleAggregateFunction(groupUniqArrayArray, Array(String))
) ENGINE=AggregatingMergeTree
PARTITION BY toYYYYMMDD(fromUnixTimestamp64Milli(hourMillis))
ORDER BY (service,signal,name,kind,unit,hourMillis)
TTL toDateTime(fromUnixTimestamp64Milli(hourMillis)) + INTERVAL 30 DAY DELETE;
CREATE MATERIALIZED VIEW IF NOT EXISTS rcagent.observation_catalog_1h_logs_mv TO rcagent.observation_catalog_1h AS
SELECT intDiv(timestampMillis,3600000)*3600000 AS hourMillis,'logs' AS signal,service,
       '' AS name,'' AS kind,'' AS unit,CAST([] AS Array(String)) AS labelKeySet
FROM rcagent.logs GROUP BY hourMillis,service;
