package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.ObservationRedaction;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** File-helper base64 must not bypass the same redaction used for ordinary tool output. */
final class WorkspaceReadRedaction {
    private WorkspaceReadRedaction() {}

    static String sanitize(String output, ObjectMapper json) {
        try {
            var node = json.readTree(output);
            if (node == null || !node.isObject() || !node.path("base64").isTextual())
                return ObservationRedaction.redact(output);
            byte[] bytes = Base64.getDecoder().decode(node.get("base64").textValue());
            var input = java.nio.ByteBuffer.wrap(bytes);
            var text = java.nio.CharBuffer.allocate(bytes.length);
            var decoder =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            var decodedStatus =
                    decoder.decode(input, text, !node.path("truncated").asBoolean(false));
            if (decodedStatus.isError() || decodedStatus.isOverflow())
                return "{\"error\":\"WORKSPACE_BINARY_NOT_PUBLISHED\"}";
            text.flip();
            String decoded = text.toString();
            ((com.fasterxml.jackson.databind.node.ObjectNode) node)
                    .put("utf8BoundaryTrimmed", input.hasRemaining());
            String redacted = ObservationRedaction.redact(decoded);
            ((com.fasterxml.jackson.databind.node.ObjectNode) node)
                    .put(
                            "base64",
                            Base64.getEncoder()
                                    .encodeToString(redacted.getBytes(StandardCharsets.UTF_8)));
            ((com.fasterxml.jackson.databind.node.ObjectNode) node)
                    .put("redacted", !redacted.equals(decoded));
            return json.writeValueAsString(node);
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            return "{\"error\":\"WORKSPACE_READ_OUTPUT_INVALID\"}";
        }
    }
}
