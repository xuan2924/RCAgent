package io.rcagent.remediation;

import com.fasterxml.jackson.databind.JsonNode;

/** Append-only verdict for one re-check; observations are self-contained evidence for the history. */
public record RecoveryVerdict(String verdict, String reason, JsonNode observations) {
    public static final String SIMULATED_RECOVERED = "SIMULATED_RECOVERED";
    public static final String NOT_RECOVERED = "NOT_RECOVERED";
    public static final String INSUFFICIENT_DATA = "INSUFFICIENT_DATA";
}
