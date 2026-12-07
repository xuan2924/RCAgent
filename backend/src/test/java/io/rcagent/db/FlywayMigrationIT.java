package io.rcagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real disposable PostgreSQL: every committed migration applies in version order in one run. */
class FlywayMigrationIT {
    private static final Pattern VERSIONED = Pattern.compile("^V(\\d+)__[a-z0-9_]+\\.sql$");
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static Flyway flyway;

    @BeforeAll static void migrateEmptyDatabase() {
        postgres.start();
        flyway = Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load();
        assertThat(flyway.info().applied()).isEmpty();
        flyway.migrate();
    }

    @AfterAll static void removeContainer() { postgres.stop(); }

    @Test void emptyDatabaseAppliesEveryCommittedMigrationInVersionOrderInOneRun() throws Exception {
        flyway.validate();
        var expected = committedMigrations();
        assertThat(expected).isNotEmpty();
        assertThat(expected).extracting(CommittedMigration::version)
            .as("committed migrations have unique sequential versions")
            .containsExactlyElementsOf(IntStream.rangeClosed(1, expected.size()).boxed().toList());

        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSameSizeAs(expected);
        for (int i = 0; i < expected.size(); i++) {
            assertThat(applied[i].getVersion().toString()).isEqualTo(Integer.toString(expected.get(i).version()));
            assertThat(applied[i].getScript()).isEqualTo(expected.get(i).filename());
            assertThat(applied[i].getState()).isEqualTo(MigrationState.SUCCESS);
        }
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().all()).allMatch(info -> info.getState() == MigrationState.SUCCESS);
        assertThat(applied).extracting(info -> info.getVersion().toString())
            .as("the core baseline and this ticket's migration were both applied")
            .contains("1", "2");
    }

    @Test void baselineReservesExtensionsAndTablesForLaterTickets() throws Exception {
        try (var db = connect()) {
            assertThat(strings(db, "SELECT extname FROM pg_extension")).contains("vector", "pg_trgm");
            assertThat(strings(db, "SELECT table_name FROM information_schema.tables WHERE table_schema='public'"))
                .contains("domain", "service_alias", "task_attachment", "runtime_config", "report_feedback",
                    "remediation_request", "recovery_verification", "outbound_event", "change_event")
                .doesNotContain("task_outbox", "workspace_network", "spring_session", "spring_session_attributes",
                    "workspace_operation", "workspace_session", "workspace_material",
                    "agent_child", "tool_approval", "embedding_request", "simulated_remediation", "simulated_verification");
            assertThat(strings(db, "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname='task_status'"))
                .noneMatch(definition -> definition.contains("WAITING_APPROVAL"));
            assertThat(strings(db, "SELECT attname FROM pg_attribute "
                + "WHERE attrelid='agent_model_invocation'::regclass AND attnum>0"))
                .doesNotContain("actor_role", "child_id");
            assertThat(strings(db, "SELECT format_type(atttypid,atttypmod) FROM pg_attribute "
                + "WHERE attrelid='agent_event'::regclass AND attname='xid'")).containsExactly("xid8");
            assertThat(strings(db, "SELECT format_type(atttypid,atttypmod) FROM pg_attribute "
                + "WHERE attrelid='knowledge_chunk_vector'::regclass AND attname='embedding'"))
                .as("a dimension-agnostic vector column supports both 1024 and 1536 spaces")
                .containsExactly("vector");
            assertThat(strings(db, "SELECT indexdef FROM pg_indexes WHERE tablename='knowledge_chunk_vector'"))
                .anyMatch(definition -> definition.contains("USING hnsw"))
                .anyMatch(definition -> definition.contains("vector(1024)"))
                .anyMatch(definition -> definition.contains("vector(1536)"));
            assertThat(strings(db, "SELECT indexdef FROM pg_indexes WHERE tablename='knowledge_chunk'"))
                .anyMatch(definition -> definition.contains("gin_trgm_ops"));
            assertThat(strings(db, "SELECT indexdef FROM pg_indexes WHERE tablename='knowledge_entry'"))
                .anyMatch(definition -> definition.contains("gin_trgm_ops"));
            assertThat(strings(db, "SELECT table_name FROM information_schema.tables WHERE table_schema='public'"))
                .contains("knowledge_chunk", "knowledge_chunk_vector")
                .doesNotContain("knowledge_vector");
        }
    }

    @Test void coreBusinessRowsReferenceTheirTaskAndCarryNoMockConstraints() throws Exception {
        try (var db = connect()) {
            assertThat(strings(db, "SELECT conrelid::regclass::text FROM pg_constraint "
                + "WHERE contype='f' AND confrelid='diagnosis_task'::regclass"))
                .contains("agent_event", "agent_evidence", "agent_report", "task_alert_context");
            assertThat(strings(db, "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE contype='c'"))
                .noneMatch(definition -> definition.contains("mock-orders") || definition.contains("RESTORE_MOCK_OUTPUT"));
        }
    }

    private static List<CommittedMigration> committedMigrations() throws IOException {
        var migrations = new ArrayList<CommittedMigration>();
        for (var resource :
                new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/*.sql")) {
            String filename = Objects.requireNonNull(resource.getFilename());
            var matcher = VERSIONED.matcher(filename);
            assertThat(matcher.matches())
                .as("Unexpected migration filename: %s", filename)
                .isTrue();
            migrations.add(new CommittedMigration(Integer.parseInt(matcher.group(1)), filename));
        }
        migrations.sort(Comparator.comparingInt(CommittedMigration::version));
        return migrations;
    }

    private record CommittedMigration(int version, String filename) {}

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    private static List<String> strings(Connection db, String sql) throws Exception {
        var values = new ArrayList<String>();
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) values.add(rows.getString(1));
        }
        return values;
    }
}
