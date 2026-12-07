package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Production code, schema and the shipped contract must not name mock-only services, verdicts,
 * actions, credentials or metric families. The mock profile is the single exempt configuration file:
 * it exists only for local fault drills and is never active by default.
 */
class NoMockHardcodingTest {
    private static final List<String> MOCK_SERVICE_NAMES =
            List.of("mock-orders", "mock-gateway", "mock-inventory");
    private static final List<String> FORBIDDEN_EVERYWHERE =
            List.of("SIMULATED_RECOVERED", "MOCK_CONTROL_TOKEN");
    private static final List<String> MOCK_PROFILE_ONLY = List.of("RESTORE_MOCK_OUTPUT");
    private static final Pattern MOCK_METRIC_FAMILY = Pattern.compile("mock\\.[a-z]");
    private static final String MOCK_PROFILE_CONFIG = "application-mock.yml";

    @Test
    void productionSourcesAndConfigurationContainNoMockServiceNames() throws IOException {
        var paths = paths();
        var files = new ArrayList<Path>();
        collect(paths.backend().resolve("src/main"), files);
        collect(paths.repository().resolve("frontend/src"), files);
        for (String name :
                List.of(
                        "compose.yml",
                        "compose.low-resource.yml",
                        ".env.example",
                        "frontend/openapi/rcagent-api.json")) {
            Path file = paths.repository().resolve(name);
            if (Files.isRegularFile(file)) files.add(file);
        }

        var hits = new ArrayList<String>();
        for (Path file : files) {
            if (file.toString().endsWith(".test.ts")) continue;
            String text = read(file);
            for (String forbidden : MOCK_SERVICE_NAMES) {
                if (text.contains(forbidden)) {
                    hits.add(paths.repository().relativize(file.toAbsolutePath().normalize())
                            + " -> " + forbidden);
                }
            }
        }
        assertThat(hits).as("mock-only service names belong to the mock module, not core").isEmpty();
    }

    @Test
    void productionCodeConfigurationSchemaAndContractContainNoMockVocabulary() throws IOException {
        var paths = paths();
        var hits = new ArrayList<String>();
        var backendFiles = new ArrayList<Path>();
        collect(paths.backend().resolve("src/main"), backendFiles);
        for (Path file : backendFiles) {
            boolean mockProfile = MOCK_PROFILE_CONFIG.equals(file.getFileName().toString());
            boolean frozenBaseline = frozenBaselineMigration(file);
            scan(paths, file, mockProfile, frozenBaseline, true, hits);
        }
        var contractFiles = new ArrayList<Path>();
        collect(paths.repository().resolve("frontend/src"), contractFiles);
        Path spec = paths.repository().resolve("frontend/openapi/rcagent-api.json");
        if (Files.isRegularFile(spec)) contractFiles.add(spec);
        for (Path file : contractFiles) scan(paths, file, false, false, false, hits);

        assertThat(hits)
                .as("mock verdict/action/credential vocabulary and mock-only metrics must not ship")
                .isEmpty();
    }

    @Test
    void composeBackendReceivesNoMockControlCredential() throws IOException {
        var paths = paths();
        for (String name : List.of("compose.yml", "compose.low-resource.yml")) {
            Path file = paths.repository().resolve(name);
            if (!Files.isRegularFile(file)) continue;
            String backend = serviceBlock(read(file), "backend");
            assertThat(backend)
                    .as("%s backend environment must not receive the mock control token", name)
                    .doesNotContain("MOCK_CONTROL_TOKEN");
        }
    }

    private static void scan(
            Paths paths,
            Path file,
            boolean mockProfile,
            boolean frozenBaseline,
            boolean backendSource,
            List<String> hits)
            throws IOException {
        String text = read(file);
        String relative =
                paths.repository().relativize(file.toAbsolutePath().normalize()).toString();
        if (!frozenBaseline) {
            for (String forbidden : FORBIDDEN_EVERYWHERE) {
                if (text.contains(forbidden)) hits.add(relative + " -> " + forbidden);
            }
        }
        if (!mockProfile) {
            for (String forbidden : MOCK_PROFILE_ONLY) {
                if (text.contains(forbidden)) hits.add(relative + " -> " + forbidden);
            }
            if (backendSource && MOCK_METRIC_FAMILY.matcher(text).find()) {
                hits.add(relative + " -> mock metric family");
            }
        }
        if (file.getFileName().toString().equals("application.yml")
                && text.contains("control-token")) {
            hits.add(relative + " -> control-token fallback");
        }
    }

    /**
     * V1-V9 are immutable history that already ran everywhere. The current schema contract starts
     * at V10; rewritten history would break Flyway checksums instead of protecting anything.
     */
    private static boolean frozenBaselineMigration(Path file) {
        Path parent = file.getParent();
        return parent != null
                && parent.getFileName().toString().equals("migration")
                && file.getFileName().toString().matches("^V[1-9]__[a-z0-9_]+\\.sql$");
    }

    /** Extracts one two-space-indented top-level service block from a Compose file. */
    private static String serviceBlock(String text, String service) {
        var block = new StringBuilder();
        boolean inside = false;
        for (String line : text.split("\\R", -1)) {
            if (line.matches("^  " + Pattern.quote(service) + ":\\s*$")) {
                inside = true;
                block.append(line).append('\n');
                continue;
            }
            if (inside && line.matches("^  [a-zA-Z0-9_-]+:\\s*$")) break;
            if (inside) block.append(line).append('\n');
        }
        assertThat(inside).as("compose service %s exists", service).isTrue();
        return block.toString();
    }

    private record Paths(Path backend, Path repository) {}

    private static Paths paths() {
        var backend = Files.exists(Path.of("src/main")) ? Path.of("") : Path.of("..", "backend");
        return new Paths(backend, backend.toAbsolutePath().normalize().getParent());
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static void collect(Path root, List<Path> files) throws IOException {
        if (!Files.isDirectory(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(path ->
                            !path.toString().endsWith(".class")
                                    && !path.toString().contains("node_modules")
                                    && !path.toString().contains("generated"))
                    .forEach(files::add);
        }
    }
}
