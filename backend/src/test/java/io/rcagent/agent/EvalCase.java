package io.rcagent.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * One offline RCA benchmark case. The scripted rounds and the fixture-backed tool data are loaded
 * from {@code checks/eval/cases}; the same file feeds deterministic replay and the operator-run
 * real-model ablation, so both modes evaluate the same fault scenarios.
 */
record EvalCase(
        String id,
        String title,
        String expectedVerdict,
        List<String> expectedRootCause,
        List<String> requiredTools,
        boolean expectDenial,
        ProtocolReplay.Trace trace,
        Map<String, JsonNode> toolData) {

    static List<EvalCase> loadAll() throws IOException {
        Path directory = casesDirectory();
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .map(EvalCase::load)
                    .toList();
        }
    }

    private static EvalCase load(Path path) {
        try {
            JsonNode root = ProtocolReplay.JSON.readTree(Files.readString(path, StandardCharsets.UTF_8));
            ProtocolReplay.validateSanitized(root);
            ObjectNode core = ProtocolReplay.JSON.createObjectNode();
            core.set("task", root.path("task"));
            core.set("rounds", root.path("rounds"));
            core.set("returns", returns(root));
            ProtocolReplay.Trace trace = ProtocolReplay.JSON.treeToValue(core, ProtocolReplay.Trace.class);
            return new EvalCase(
                    required(root, "id"),
                    required(root, "title"),
                    required(root, "expectedVerdict"),
                    strings(root.path("expectedRootCause")),
                    strings(root.path("requiredTools")),
                    root.path("expectDenial").asBoolean(false),
                    trace,
                    toolData(root.path("toolData")));
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Invalid eval case " + path + ": " + failure.getMessage(), failure);
        }
    }

    /** Explicit returns win; otherwise each scripted call maps to its tool's declared fixture. */
    private static JsonNode returns(JsonNode root) {
        if (root.has("returns")) return root.get("returns");
        JsonNode toolData = root.path("toolData");
        var denied = new java.util.HashSet<String>();
        for (JsonNode round : root.path("rounds")) {
            if (round.hasNonNull("afterDenied")) denied.add(round.path("afterDenied").asText());
        }
        ObjectNode returns = ProtocolReplay.JSON.createObjectNode();
        for (JsonNode round : root.path("rounds")) {
            for (JsonNode call : round.path("calls")) {
                String id = call.path("id").asText();
                JsonNode output = toolData.get(call.path("name").asText());
                if (output != null && !denied.contains(id) && !returns.has(id)) {
                    returns.set(id, output);
                }
            }
        }
        return returns;
    }

    private static Map<String, JsonNode> toolData(JsonNode node) {
        var data = new LinkedHashMap<String, JsonNode>();
        node.fields().forEachRemaining(entry -> data.put(entry.getKey(), entry.getValue()));
        return Map.copyOf(data);
    }

    private static List<String> strings(JsonNode node) {
        var values = new ArrayList<String>();
        if (node instanceof ArrayNode array) array.forEach(value -> values.add(value.asText()));
        return List.copyOf(values);
    }

    private static String required(JsonNode root, String field) {
        String value = root.path(field).asText("");
        if (value.isBlank()) throw new IllegalArgumentException("missing " + field);
        return value;
    }

    private static Path casesDirectory() {
        for (Path candidate : List.of(Path.of("..", "checks", "eval", "cases"), Path.of("checks", "eval", "cases"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("checks/eval/cases not found from " + Path.of("").toAbsolutePath());
    }
}
