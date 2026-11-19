package io.rcagent.common;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.util.*;
import java.util.regex.Pattern;

class MigrationVersionTest {
    private static final Pattern VERSIONED = Pattern.compile("^V(\\d+)__[a-z0-9_]+\\.sql$");

    @Test
    void flywayMigrationsHaveUniqueSequentialVersionsWithoutConflicts() throws Exception {
        Resource[] resources =
                new PathMatchingResourcePatternResolver()
                        .getResources("classpath*:db/migration/*.sql");
        assertThat(resources).isNotEmpty();
        var seen = new TreeMap<Integer, String>();
        for (Resource resource : resources) {
            String filename = Objects.requireNonNull(resource.getFilename());
            var matcher = VERSIONED.matcher(filename);
            assertThat(matcher.matches())
                    .as("Unexpected migration filename: %s", filename)
                    .isTrue();
            int version = Integer.parseInt(matcher.group(1));
            String previous = seen.put(version, filename);
            assertThat(previous)
                    .as("Duplicate Flyway migration version V%d: %s vs %s", version, previous, filename)
                    .isNull();
        }
        var expected = java.util.stream.IntStream.rangeClosed(1, seen.size()).boxed().toList();
        assertThat(new ArrayList<>(seen.keySet())).containsExactlyElementsOf(expected);
    }
}
