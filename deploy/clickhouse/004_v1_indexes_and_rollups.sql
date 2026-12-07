-- Clean-volume rollups. No ALTER upgrade path: ticket 02 is a one-time cutover onto fresh volumes.
CREATE TABLE IF NOT EXISTS rcagent.metrics_1m (
    minuteMillis Int64,
    service LowCardinality(String), instance String, name LowCardinality(String),
    kind LowCardinality(String), unit LowCardinality(String),
    -- Canonical label identity: toJSONString of the sorted native map, identical to raw-path reads.
    labelsJson String,
    minimum AggregateFunction(min, Float64),
    maximum AggregateFunction(max, Float64),
    average AggregateFunction(avg, Float64),
    latest AggregateFunction(argMax, Float64, Tuple(Int64, UUID)),
    samples AggregateFunction(uniqExact, UUID)
) ENGINE=AggregatingMergeTree
PARTITION BY toYYYYMMDD(fromUnixTimestamp64Milli(minuteMillis))
-- Minute leads inside (service,name,kind), so a time window prunes granules before instance/labels expansion.
ORDER BY (service,name,kind,minuteMillis,instance,labelsJson)
TTL toDateTime(fromUnixTimestamp64Milli(minuteMillis)) + INTERVAL 30 DAY DELETE;

-- Queries use raw history before this boundary. No unsafe POPULATE race or partial historical rollup.
CREATE TABLE IF NOT EXISTS rcagent.metrics_1m_epoch (startMillis Int64)
ENGINE=MergeTree ORDER BY tuple();
-- Counters are rolled up too: LAST is reset-agnostic and uses the newest sample per minute.
CREATE MATERIALIZED VIEW IF NOT EXISTS rcagent.metrics_1m_mv TO rcagent.metrics_1m AS
SELECT intDiv(timestampMillis,60000)*60000 AS minuteMillis,
       service,instance,name,kind,unit,toJSONString(labels) AS labelsJson,
       minState(value) AS minimum, maxState(value) AS maximum,
       avgState(value) AS average,
       argMaxState(value,tuple(timestampMillis,eventId)) AS latest,
       uniqExactState(eventId) AS samples
FROM rcagent.metrics
GROUP BY service,instance,name,kind,unit,labelsJson,minuteMillis;
INSERT INTO rcagent.metrics_1m_epoch
SELECT (intDiv(toUnixTimestamp64Milli(now64(3)),60000)+1)*60000
WHERE NOT EXISTS (SELECT 1 FROM rcagent.metrics_1m_epoch);
-- avgState is ingestion-weighted under replay. Exact AVG queries continue using raw FINAL.
