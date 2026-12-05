package io.rcagent.telemetry.read;

import java.time.Instant;

/** TTL-safe range: DateTime64 storage uses a DateTime expiry with 30 days of headroom. */
public final class TelemetryTime {
    private static final Instant MIN=Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant MAX_EXCLUSIVE=Instant.parse("2106-01-01T00:00:00Z");
    private TelemetryTime() {}
    public static boolean supported(Instant value) { return value!=null && !value.isBefore(MIN) && value.isBefore(MAX_EXCLUSIVE); }
    public static boolean supportedEnd(Instant value) { return value!=null && !value.isBefore(MIN) && !value.isAfter(MAX_EXCLUSIVE); }
}
