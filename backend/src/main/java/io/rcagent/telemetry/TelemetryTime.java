package io.rcagent.telemetry;

import java.time.Instant;

/** DateTime64(3) supported range; reject protocol-valid timestamps that the store cannot represent. */
final class TelemetryTime {
    private static final Instant MIN=Instant.parse("1900-01-01T00:00:00Z");
    private static final Instant MAX_EXCLUSIVE=Instant.parse("2300-01-01T00:00:00Z");
    private TelemetryTime() {}
    static boolean supported(Instant value) { return value!=null && !value.isBefore(MIN) && value.isBefore(MAX_EXCLUSIVE); }
}
