package io.rcagent.telemetry.traces;

/** Canonical query identifier: lowercase W3C trace ID, excluding the absent all-zero value. */
public final class TraceId {
    public static final String PATTERN = "(?!0{32}$)[0-9a-f]{32}";
    private TraceId() {}
    public static boolean valid(String value) { return value != null && value.matches(PATTERN); }
}
