package io.rcagent.db;

import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class FlywayMigrationIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    @Test void migratesEmptyDatabaseThroughAllHistoricalVersions() {
        var flyway = Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load();
        assertThat(flyway.info().applied()).isEmpty();
        flyway.migrate();
        flyway.validate();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().toString())
            .containsSubsequence(IntStream.rangeClosed(1, 23).mapToObj(Integer::toString).toList());
        assertThat(flyway.info().pending()).isEmpty();
    }
}
