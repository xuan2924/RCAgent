package io.rcagent.alert;

import com.fasterxml.jackson.databind.JsonNode;

/** Converts one upstream alert payload format into the canonical webhook projection. */
public interface AlertSourceAdapter {
    /** Stable source type used to select the adapter. */
    String type();

    AlertWebhook parse(JsonNode body);
}
