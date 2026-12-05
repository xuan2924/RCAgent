package io.rcagent.telemetry.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class IngestionWatermarkTest {
    private static final Instant T = Instant.parse("2026-01-01T00:10:00Z");

    @Test
    void windowEndingAfterTheStoredWatermarkIsLagging() {
        var watermark = new IngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(1))).isFalse();
    }

    @Test
    void windowEndingAtOrBeforeTheStoredWatermarkIsCovered() {
        var watermark = new IngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T)).isTrue();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.minusSeconds(30))).isTrue();
    }

    @Test
    void windowIsCoveredOnlyUpToTheSlowestSeenPartition() {
        var watermark = new IngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-0", T.plusSeconds(60));
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-1", T);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(30))).isFalse();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T)).isTrue();
        watermark.advance(IngestionWatermark.Signal.LOGS, "logs-1", T.plusSeconds(60));
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS, T.plusSeconds(30))).isTrue();
    }

    @Test
    void signalWithNoStoredBatchIsNeverCoveredAndSignalsAreIndependent() {
        var watermark = new IngestionWatermark();
        watermark.advance(IngestionWatermark.Signal.LOGS, T);
        assertThat(watermark.covers(IngestionWatermark.Signal.METRICS, T.minusSeconds(60))).isFalse();
    }
}
