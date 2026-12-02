package io.rcagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real disposable PostgreSQL: the repository ships exactly one clean core baseline. */
class FlywayMigrationIT {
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

    @Test void emptyDatabaseMigratesFromASingleCoreBaselineInOneRun() {
        flyway.validate();
        var applied = flyway.info().applied();
        assertThat(applied).hasSize(1);
        assertThat(applied[0].getVersion().toString()).isEqualTo("1");
        assertThat(applied[0].getScript()).isEqualTo("V1__core_schema.sql");
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test void baselineReservesExtensionsAndTablesForLaterTickets() throws Exception {
        try (var db = connect()) {
            assertThat(strings(db, "SELECT extname FROM pg_extension")).contains("vector", "pg_trgm");
            assertThat(strings(db, "SELECT table_name FROM information_schema.tables WHERE table_schema='public'"))
                .contains("domain", "service_alias", "task_attachment", "runtime_config", "report_feedback",
                    "remediation_request", "recovery_verification", "outbound_event")
                .doesNotContain("task_outbox", "workspace_network", "spring_session", "spring_session_attributes",
                    "workspace_operation", "workspace_session", "workspace_material");
            assertThat(strings(db, "SELECT format_type(atttypid,atttypmod) FROM pg_attribute "
                + "WHERE attrelid='agent_event'::regclass AND attname='xid'")).containsExactly("xid8");
            assertThat(strings(db, "SELECT format_type(atttypid,atttypmod) FROM pg_attribute "
                + "WHERE attrelid='knowledge_vector'::regclass AND attname='embedding'")).containsExactly("vector(1536)");
            assertThat(strings(db, "SELECT indexdef FROM pg_indexes WHERE tablename='knowledge_vector'"))
                .anyMatch(definition -> definition.contains("USING hnsw"));
            assertThat(strings(db, "SELECT indexdef FROM pg_indexes WHERE tablename='knowledge_entry'"))
                .anyMatch(definition -> definition.contains("gin_trgm_ops"));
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
