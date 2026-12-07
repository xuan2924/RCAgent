package io.rcagent.telemetry.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Cluster-visible watermark in Redis. Every replica writes its own partitions into one hash per signal, so a Pod that
 * has never seen a partition still reads the group's true coverage. Revoking a partition clears only the lag view;
 * the durable event-time watermark survives for the next owner.
 */
public class RedisIngestionWatermark implements IngestionWatermark {
    private static final Logger log = LoggerFactory.getLogger(RedisIngestionWatermark.class);
    private static final DefaultRedisScript<String> MERGE = new DefaultRedisScript<>("""
            local current = redis.call('HGET', KEYS[1], ARGV[1])
            local observed = tonumber(ARGV[2])
            local lag = ARGV[3]
            if current then
              local ok, decoded = pcall(cjson.decode, current)
              if ok and decoded then
                local old = tonumber(decoded['maxObservedEpochMs'])
                if old and old > observed then observed = old end
                if lag == '' and decoded['consumerLag'] ~= nil and decoded['consumerLag'] ~= cjson.null then
                  lag = tostring(decoded['consumerLag'])
                end
              end
            end
            if ARGV[6] == 'handoff' then lag = '' end
            local entry = { maxObservedEpochMs = observed, updatedAtEpochMs = tonumber(ARGV[4]),
                            consumerLag = (lag == '') and cjson.null or tonumber(lag) }
            local encoded = cjson.encode(entry)
            redis.call('HSET', KEYS[1], ARGV[1], encoded)
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[5]))
            return encoded
            """, String.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;
    private final Duration freshness;
    private final Clock clock;

    public RedisIngestionWatermark(StringRedisTemplate redis, ObjectMapper json, Duration ttl, Duration freshness) {
        this(redis, json, ttl, freshness, Clock.systemUTC());
    }

    RedisIngestionWatermark(StringRedisTemplate redis, ObjectMapper json, Duration ttl, Duration freshness, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
        this.freshness = freshness;
        this.clock = clock;
    }

    @Override public void advance(Signal signal, String partition, Instant storedUpTo) {
        merge(signal, partition, storedUpTo.toEpochMilli(), null, "advance");
    }

    @Override public void heartbeat(Signal signal, String partition, Long consumerLag) {
        merge(signal, partition, 0, consumerLag, "heartbeat");
    }

    @Override public void handoff(Signal signal, String partition) {
        merge(signal, partition, 0, null, "handoff");
    }

    private void merge(Signal signal, String partition, long observedMillis, Long lag, String mode) {
        redis.execute(MERGE, List.of(key(signal)), partition, Long.toString(observedMillis),
                lag == null ? "" : Long.toString(lag), Long.toString(clock.millis()),
                Long.toString(ttl.toSeconds()), mode);
    }

    @Override public boolean covers(Signal signal, Instant windowEnd) {
        long now = clock.millis();
        try {
            Map<Object, Object> raw = redis.opsForHash().entries(key(signal));
            var entries = new ArrayList<IngestionWatermarkEntry>(raw.size());
            long zombieBefore = now - ttl.toMillis();
            for (Object value : raw.values()) {
                IngestionWatermarkEntry entry = entry(value);
                if (entry.updatedAtEpochMs() >= zombieBefore) entries.add(entry);
            }
            return WatermarkCoverage.covers(entries, windowEnd, now, freshness.toMillis());
        } catch (DataAccessException unavailable) {
            // No distributed coverage proof: answer conservatively instead of claiming data that may not be consumed.
            log.debug("Redis watermark unavailable; reporting the window as not covered");
            return false;
        }
    }

    private IngestionWatermarkEntry entry(Object value) {
        try {
            var node = json.readTree(String.valueOf(value));
            Long lag = node.hasNonNull("consumerLag") ? node.get("consumerLag").asLong() : null;
            return new IngestionWatermarkEntry(node.path("maxObservedEpochMs").asLong(), node.path("updatedAtEpochMs").asLong(), lag);
        } catch (java.io.IOException invalid) {
            return new IngestionWatermarkEntry(0, 0, null);
        }
    }

    private static String key(Signal signal) { return "rcagent:watermark:" + signal.name().toLowerCase(Locale.ROOT); }

    /** Read-only diagnostic view used by the rebalance integration test. */
    public Map<String, IngestionWatermarkEntry> snapshot(Signal signal) {
        Map<Object, Object> raw = redis.opsForHash().entries(key(signal));
        var result = new TreeMap<String, IngestionWatermarkEntry>();
        raw.forEach((partition, value) -> result.put(String.valueOf(partition), entry(value)));
        return result;
    }
}
