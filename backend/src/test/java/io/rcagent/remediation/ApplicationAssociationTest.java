package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

class ApplicationAssociationTest {
    @Test
    void associationQueriesContainNoSqlJoin() throws Exception {
        for (String mapper :
                List.of("AlertReadMapper", "RemediationMapper", "VerificationMapper")) {
            try (var stream =
                    getClass().getClassLoader().getResourceAsStream("mappers/" + mapper + ".xml")) {
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                        .doesNotContainPattern("(?i)\\bJOIN\\b");
            }
        }
    }
}
