package io.rcagent.telemetry.changes;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real PostgreSQL: the V5 table, idempotent insert and typed query round-trip through MyBatis. */
class ChangeEventStoreIT {
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static org.apache.ibatis.session.SqlSessionFactory sessions;

    @BeforeAll static void migrate() throws Exception {
        postgres.start();
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
        var dataSource = new UnpooledDataSource("org.postgresql.Driver", postgres.getJdbcUrl(),
                postgres.getUsername(), postgres.getPassword());
        var configuration = new Configuration();
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        configuration.addMapper(ChangeEventMapper.class);
        try (var input = Resources.getResourceAsStream("mappers/ChangeEventMapper.xml")) {
            new XMLMapperBuilder(input, configuration, "mappers/ChangeEventMapper.xml", configuration.getSqlFragments()).parse();
        }
        configuration.setEnvironment(new Environment("it", new JdbcTransactionFactory(), dataSource));
        sessions = new SqlSessionFactoryBuilder().build(configuration);
    }

    @AfterAll static void stop() { postgres.stop(); }

    @Test void insertIsIdempotentAndTheTimelineIsFilteredByServiceTypeAndWindow() {
        try (var session = sessions.openSession(true)) {
            var store = new MyBatisChangeEventStore(session.getMapper(ChangeEventMapper.class), new ObjectMapper());
            var id = UUID.randomUUID();
            var occurred = Instant.parse("2026-01-01T00:00:00Z");
            var event = new ChangeEvent(id, "orders", "prod", ChangeType.DEPLOY, "deploy", "rolled out",
                    "1.0", "1.1", "ci", "mock", occurred, Map.of("revision", 7));
            assertThat(store.insert(event)).isTrue();
            assertThat(store.insert(event)).isFalse();

            var found = store.query("orders", occurred.minusSeconds(60), occurred.plusSeconds(60), ChangeType.DEPLOY, 10, 0);
            assertThat(found).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(id);
                assertThat(row.changeType()).isEqualTo(ChangeType.DEPLOY);
                assertThat(row.metadata()).containsEntry("revision", 7);
            });
            assertThat(store.query("orders", occurred.minusSeconds(60), occurred.plusSeconds(60), ChangeType.CONFIG, 10, 0)).isEmpty();
            assertThat(store.query("gateway", occurred.minusSeconds(60), occurred.plusSeconds(60), null, 10, 0)).isEmpty();
        }
    }
}
