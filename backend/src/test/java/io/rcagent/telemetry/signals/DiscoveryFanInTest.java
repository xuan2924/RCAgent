package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.read.VolatileReadCache;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

/** Hold reads open to measure *overlapping misses*, not wall time on a pretend database. */
class DiscoveryFanInTest {
    enum Mode { DIRECT, COLD_CACHE, REDIS_UNAVAILABLE }
    static final int CLIENTS = 16;
    static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @Test void countOriginReadsForIdenticalMixedAndDistinctWindows() throws Exception {
        for (Mode mode : Mode.values()) for (int windows : List.of(1, 4, 16)) {
            for (int batch = 0; batch < 3; batch++) {
                int reads = runBatch(mode, windows);
                System.out.printf("discovery_fanin mode=%s windows=%d clients=%d batch=%d originReads=%d%n",
                        mode, windows, CLIENTS, batch + 1, reads);
                assertThat(reads).isEqualTo(mode == Mode.DIRECT ? CLIENTS : windows);
            }
        }
    }

    private int runBatch(Mode mode, int windows) throws Exception {
        var reads = new AtomicInteger();
        var release = new CountDownLatch(1);
        var transport = new ClickHouseTransport() {
            public String query(String sql, Map<String,String> parameters) {
                reads.incrementAndGet();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new AssertionError("origin not released");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                return "{\"service\":\"s-" + parameters.get("start") + "\"}";
            }
            public void insertRows(String table, String columns, java.util.List<String> rows) { throw new AssertionError("unexpected write"); }
        };
        var redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String,String> values = mock(ValueOperations.class);
        if (mode == Mode.REDIS_UNAVAILABLE) when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("fixture"));
        else when(redis.opsForValue()).thenReturn(values); // every read misses; no hot-cache hits
        var service = new ObservationDiscovery(transport, new ObjectMapper(), mode == Mode.DIRECT ? null : new VolatileReadCache(redis));
        var threads = new CopyOnWriteArrayList<Thread>();
        var pool = new ThreadPoolExecutor(CLIENTS, CLIENTS, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(CLIENTS),
                r -> { var t = new Thread(r); threads.add(t); return t; });
        var futures = new ArrayList<Future<ObservationDiscovery.ServicesResult>>();
        try {
            for (int n = 0; n < CLIENTS; n++) {
                // Distinct windows are one hour apart so the hourly cache alignment keeps them distinct.
                Instant start = START.plusSeconds(3600L * (n % windows));
                futures.add(pool.submit(() -> service.services(start, start.plusSeconds(60))));
            }
            // Do not assume a sleep guarantees overlap. Each caller is waiting *inside* the read path.
            await().atMost(Duration.ofSeconds(8)).until(() -> threads.size() == CLIENTS && threads.stream().allMatch(t -> {
                var state = t.getState();
                return (state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING) &&
                        Arrays.stream(t.getStackTrace()).anyMatch(frame -> frame.getClassName().equals(ObservationDiscovery.class.getName()) && frame.getMethodName().equals("services"));
            }));
            release.countDown();
            for (int n = 0; n < CLIENTS; n++) {
                var result = futures.get(n).get(5, TimeUnit.SECONDS);
                assertThat(result.services()).containsExactly("s-" + START.plusSeconds(3600L * (n % windows)).toEpochMilli());
            }
            return reads.get();
        } finally {
            release.countDown(); pool.shutdownNow(); assertThat(pool.awaitTermination(5,TimeUnit.SECONDS)).isTrue();
        }
    }
}
