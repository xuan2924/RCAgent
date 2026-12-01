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
    -- Native map: label filters use mapContains/element access instead of JSON parsing.
    labels Map(LowCardinality(String), String),
    value Float64,
    ingestedAt DateTime64(3,'UTC') DEFAULT now64(3)
) ENGINE=ReplacingMergeTree(ingestedAt)
PARTITION BY toYYYYMMDD(observedAt)
-- Time leads within (service,name) so window scans are range reads; eventId keeps replay deduplication exact.
ORDER BY (service,name,timestampMillis,eventId)
TTL toDateTime(observedAt) + INTERVAL 30 DAY DELETE;
CREATE MATERIALIZED VIEW IF NOT EXISTS rcagent.observation_catalog_1h_metrics_mv TO rcagent.observation_catalog_1h AS
SELECT intDiv(timestampMillis,3600000)*3600000 AS hourMillis,'metrics' AS signal,service,name,kind,unit,
       groupUniqArrayArray(CAST(mapKeys(labels) AS Array(String))) AS labelKeySet
FROM rcagent.metrics GROUP BY hourMillis,service,name,kind,unit;
