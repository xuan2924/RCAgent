package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

class WorkspaceReadRedactionTest {
    @Test
    void base64FileSnapshotCannotHidePlaintextCredentialsFromRedaction() throws Exception {
        var json = new ObjectMapper();
        String content = "Authorization: Bearer secret-value";
        String output =
                json.writeValueAsString(
                        Map.of(
                                "path",
                                "artifacts/a",
                                "base64",
                                Base64.getEncoder()
                                        .encodeToString(content.getBytes(StandardCharsets.UTF_8)),
                                "truncated",
                                false));
        var sanitized = json.readTree(WorkspaceReadRedaction.sanitize(output, json));
        String retained =
                new String(
                        Base64.getDecoder().decode(sanitized.get("base64").textValue()),
                        StandardCharsets.UTF_8);
        assertThat(retained).doesNotContain("secret-value");
        assertThat(sanitized.get("redacted").booleanValue()).isTrue();
    }

    @Test
    void truncatedUtf8PrefixRetainsCompleteCharactersRatherThanBecomingBinary() throws Exception {
        var json = new ObjectMapper();
        byte[] prefix = Arrays.copyOf("中".repeat(1366).getBytes(StandardCharsets.UTF_8), 4096);
        var retained =
                json.readTree(
                        WorkspaceReadRedaction.sanitize(
                                json.writeValueAsString(
                                        Map.of(
                                                "path",
                                                "artifacts/a",
                                                "base64",
                                                Base64.getEncoder().encodeToString(prefix),
                                                "truncated",
                                                true)),
                                json));
        assertThat(
                        new String(
                                Base64.getDecoder().decode(retained.get("base64").textValue()),
                                StandardCharsets.UTF_8))
                .isEqualTo("中".repeat(1365));
        assertThat(retained.get("truncated").booleanValue()).isTrue();
        assertThat(retained.get("utf8BoundaryTrimmed").booleanValue()).isTrue();
    }

    @Test
    void arbitraryBinaryOrMalformedFileOutputIsNotPublishedAsText() {
        var json = new ObjectMapper();
        assertThat(WorkspaceReadRedaction.sanitize("{\"base64\":\"/w==\"}", json))
                .contains("BINARY_NOT_PUBLISHED");
        assertThat(WorkspaceReadRedaction.sanitize("{\"base64\":\"bad!\"}", json))
                .contains("READ_OUTPUT_INVALID");
    }
}
