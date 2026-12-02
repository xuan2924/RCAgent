package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** Core code, configuration and the shipped frontend must not name mock-only services. */
class NoMockHardcodingTest {
    private static final List<String> FORBIDDEN = List.of("mock-orders", "mock-gateway", "mock-inventory");

    @Test
    void productionSourcesAndConfigurationContainNoMockServiceNames() throws IOException {
        var backend = Files.exists(Path.of("src/main")) ? Path.of("") : Path.of("..", "backend");
        var repository = backend.toAbsolutePath().normalize().getParent();
        var files = new ArrayList<Path>();
        collect(backend.resolve("src/main"), files);
        collect(repository.resolve("frontend/src"), files);
        for (String name :
                List.of(
                        "compose.yml",
                        "compose.low-resource.yml",
                        ".env.example",
                        "frontend/openapi/rcagent-api.json")) {
            Path file = repository.resolve(name);
            if (Files.isRegularFile(file)) files.add(file);
        }

        var hits = new ArrayList<String>();
        for (Path file : files) {
            if (file.toString().endsWith(".test.ts")) continue;
            String text = Files.readString(file, StandardCharsets.UTF_8);
            for (String forbidden : FORBIDDEN) {
                if (text.contains(forbidden)) {
                    hits.add(repository.relativize(file.toAbsolutePath().normalize()) + " -> " + forbidden);
                }
            }
        }
        assertThat(hits).as("mock-only service names belong to the mock module, not core").isEmpty();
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
