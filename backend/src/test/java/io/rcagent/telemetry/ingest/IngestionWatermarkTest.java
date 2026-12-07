package io.rcagent.telemetry.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class IngestionWatermarkTest {
    private static final Instant T = Instant.parse("2026-01-01T00:10:00Z");

    @Test
    void windowEndingAfterTheStoredWatermarkIsLagging() {
        var watermark = new InMemoryIngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(1))).isFalse();
    }

    @Test
    void windowEndingAtOrBeforeTheStoredWatermarkIsCovered() {
        var watermark = new InMemoryIngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T)).isTrue();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.minusSeconds(30))).isTrue();
    }

    @Test
    void windowIsCoveredOnlyUpToTheSlowestSeenPartition() {
        var watermark = new InMemoryIngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-0", T.plusSeconds(60));
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-1", T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(30))).isFalse();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T)).isTrue();
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-1", T.plusSeconds(60));
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(30))).isTrue();
    }

    @Test
    void signalWithNoStoredBatchIsNeverCoveredAndSignalsAreIndependent() {
        var watermark = new InMemoryIngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.METRICS, T.minusSeconds(60))).isFalse();
    }

    @Test
    void idlePartitionCaughtUpByHeartbeatDoesNotLookPermanentlyLagging() {
        var now = new MutableClock(Instant.parse("2026-01-01T01:00:00Z"));
        var watermark = new InMemoryIngestionWatermark(now, java.time.Duration.ofMinutes(2));
        watermark.heartbeat(IngestionWatermark.Signal.METRICS, "metrics-7", 0L);
        assertThat(watermark.covers(IngestionWatermark.Signal.METRICS, now.instant().minusSeconds(10))).isTrue();
    }

    @Test
    void realConsumerLagIsNeverCoveredEvenWhenTheHeartbeatIsFresh() {
        var now = new MutableClock(Instant.parse("2026-01-01T01:00:00Z"));
        var watermark = new InMemoryIngestionWatermark(now, java.time.Duration.ofMinutes(2));
        watermark.heartbeat(IngestionWatermark.Signal.LOGS, "logs-0", 17L);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, now.instant().minusSeconds(10))).isFalse();
    }

    @Test
    void staleHeartbeatFallsBackToTheDurableWatermarkAndHandoffKeepsIt() {
        var now = new MutableClock(Instant.parse("2026-01-01T01:00:00Z"));
        var watermark = new InMemoryIngestionWatermark(now, java.time.Duration.ofMinutes(2));
        watermark.heartbeat(IngestionWatermark.Signal.LOGS, "logs-0", 0L);
        now.advance(java.time.Duration.ofMinutes(5));
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, now.instant().minusSeconds(10))).isFalse();

        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-0", now.instant().minusSeconds(30));
        watermark.handoff(IngestionWatermark.Signal.LOGS, "logs-0");
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, now.instant().minusSeconds(45))).isTrue();
    }

    private static final class MutableClock extends java.time.Clock {
        private Instant current;
        MutableClock(Instant current) { this.current = current; }
        void advance(java.time.Duration duration) { current = current.plus(duration); }
        @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
        @Override public long millis() { return current.toEpochMilli(); }
    }
}
