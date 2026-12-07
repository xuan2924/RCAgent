package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.mybatis.UuidTypeHandler;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.time.Instant;
import java.util.*;

import javax.sql.DataSource;

/** Real MyBatis XML and bindings against a JDBC protocol double; no PostgreSQL is started. */
class AlertMapperTest {
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final String id = "a".repeat(64);

    private SqlSession session() throws Exception {
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(connection.getAutoCommit()).thenReturn(true);
        var configuration =
                new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String resource :
                List.of(
                        "mappers/AlertMapper.xml",
                        "mappers/AlertReadMapper.xml",
                        "mappers/TaskMapper.xml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
                assertThat(input).isNotNull();
                new XMLMapperBuilder(
                                input, configuration, resource, configuration.getSqlFragments())
                        .parse();
            }
        }
        return new SqlSessionFactoryBuilder().build(configuration).openSession(true);
    }

    @Test
    void guardAndTaskLocksAreExplicitAndBoundedByTheExistingContract() throws Exception {
        try (var session = session()) {
            var config = session.getConfiguration();
            assertThat(config.hasStatement("io.rcagent.alert.AlertMapper.lockGuard")).isFalse();
            assertThat(
                            config.getMappedStatement("io.rcagent.alert.AlertMapper.lockTimeout")
                                    .getBoundSql(null)
                                    .getSql())
                    .contains("lock_timeout", "2s");
            assertThat(
                            config.getMappedStatement("io.rcagent.task.TaskMapper.lockMany")
                                    .getBoundSql(Map.of("ids", Set.of(UUID.randomUUID())))
                                    .getSql())
                    .contains("ORDER BY id FOR UPDATE")
                    .doesNotContain("${");
        }
    }

    @Test
    void archiveUpsertsNeverEraseAnExistingTaskLink() throws Exception {
        try (var session = session()) {
            var config = session.getConfiguration();
            var start = Instant.parse("2026-01-01T00:00:00Z");
            var alert = new AlertRows.Archive(id, "primary", "orders", "n", "{}", "FIRING", start, null, null, start, start);
            var group = new AlertRows.Group(id, "primary", "orders", "{}", null, null);
            String alertSql = config.getMappedStatement("io.rcagent.alert.AlertMapper.upsertAlerts")
                    .getBoundSql(Map.of("rows", List.of(alert))).getSql();
            String groupSql = config.getMappedStatement("io.rcagent.alert.AlertMapper.upsertGroups")
                    .getBoundSql(Map.of("rows", List.of(group))).getSql();
            assertThat(alertSql).contains("COALESCE(EXCLUDED.task_id,alert_record.task_id)");
            assertThat(groupSql).contains("COALESCE(EXCLUDED.task_id,alert_group.task_id)")
                    .contains("COALESCE(EXCLUDED.last_task_created_at,alert_group.last_task_created_at)");
        }
    }

    @Test
    void runtimeReadsFrozenTriggerEventsAndCooldownMergesWithoutRereadingAlertState() throws Exception {
        try (var session=session()) {
            var sql=session.getConfiguration().getMappedStatement("io.rcagent.alert.AlertMapper.taskContext").getBoundSql(UUID.randomUUID()).getSql();
            assertThat(sql).contains("input_snapshot", "statusAtIntake", "TRIGGER", "MERGED_IN_COOLDOWN",
                    "task_alert_context", "NOT EXISTS").doesNotContain("LIMIT 9");
        }
    }

    @Test
    void groupPersistenceBindsNativeUuidAndUntrustedMetadataAsValues() throws Exception {
        when(statement.getUpdateCount()).thenReturn(1);
        UUID task = UUID.randomUUID();
        var row =
                new AlertRows.Group(
                        id,
                        "primary",
                        "orders",
                        "{\"label\":\"untrusted ' value\"}",
                        task,
                        Instant.parse("2026-01-01T00:00:00Z"));
        try (var session = session()) {
            assertThat(session.getMapper(AlertMapper.class).upsertGroups(List.of(row)))
                    .isEqualTo(1);
            verify(statement).setString(4, row.labels());
            verify(statement).setObject(5, task, Types.OTHER);
            verify(connection)
                    .prepareStatement(
                            argThat(
                                    sql ->
                                            !sql.contains("untrusted")
                                                    && sql.contains("ON CONFLICT")));
        }
    }

    @Test
    void sourceInstantsBindBigintWithoutReplacingTaskTimestampMappings() throws Exception {
        when(statement.getUpdateCount()).thenReturn(1);
        var start = Instant.parse("2026-01-01T00:00:00.123456789Z");
        var row =
                new AlertRows.Archive(
                        id, "primary", "orders", "test", "{}", "FIRING", start, null, null, start,
                        start);
        try (var session = session()) {
            assertThat(
                            session.getConfiguration()
                                    .getTypeHandlerRegistry()
                                    .getTypeHandler(Instant.class))
                    .isInstanceOf(org.apache.ibatis.type.InstantTypeHandler.class);
            assertThat(session.getMapper(AlertMapper.class).upsertAlerts(List.of(row)))
                    .isEqualTo(1);
            verify(statement).setLong(7, 1767225600123456789L);
            verify(statement).setNull(8, Types.BIGINT);
        }
    }

    @Test
    void eventCountersAndSourceNanosecondsRoundTripThroughTheRecordConstructor() throws Exception {
        var result = mock(ResultSet.class);
        var metadata = mock(ResultSetMetaData.class);
        String[] columns = {
            "id",
            "alert_id",
            "group_id",
            "status",
            "starts_at_nanos",
            "ends_at_nanos",
            "annotations",
            "group_key",
            "receiver",
            "first_received_at",
            "last_received_at",
            "deliveries",
            "truncated_alerts"
        };
        when(statement.execute()).thenReturn(true);
        when(statement.getResultSet()).thenReturn(result);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(result.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnCount()).thenReturn(columns.length);
        for (int i = 0; i < columns.length; i++) {
            boolean integer =
                    columns[i].endsWith("_nanos")
                            || columns[i].equals("deliveries")
                            || columns[i].equals("truncated_alerts");
            boolean timestamp = columns[i].endsWith("received_at");
            when(metadata.getColumnLabel(i + 1)).thenReturn(columns[i]);
            when(metadata.getColumnType(i + 1))
                    .thenReturn(
                            integer
                                    ? Types.BIGINT
                                    : timestamp ? Types.TIMESTAMP_WITH_TIMEZONE : Types.VARCHAR);
            when(metadata.getColumnClassName(i + 1))
                    .thenReturn(
                            integer
                                    ? Long.class.getName()
                                    : timestamp
                                            ? Timestamp.class.getName()
                                            : String.class.getName());
        }
        when(result.next()).thenReturn(true, false);
        when(result.getString("id")).thenReturn(id);
        when(result.getString("alert_id")).thenReturn(id);
        when(result.getString("group_id")).thenReturn(id);
        when(result.getString("status")).thenReturn("RESOLVED");
        when(result.getString("annotations")).thenReturn("{}");
        when(result.getString("group_key")).thenReturn("group");
        when(result.getString("receiver")).thenReturn("rcagent");
        var start = Instant.parse("2026-01-01T00:00:00.123456789Z");
        var end = start.plusSeconds(60);
        var received = Instant.parse("2026-01-01T00:02:00Z");
        when(result.getLong("starts_at_nanos")).thenReturn(1767225600123456789L);
        when(result.getLong("ends_at_nanos")).thenReturn(1767225660123456789L);
        when(result.getTimestamp("first_received_at")).thenReturn(Timestamp.from(received));
        when(result.getTimestamp("last_received_at")).thenReturn(Timestamp.from(received));
        when(result.getLong("deliveries")).thenReturn(3L);
        when(result.getLong("truncated_alerts")).thenReturn(2L);
        try (var session = session()) {
            assertThat(session.getMapper(AlertReadMapper.class).events(id, null, 11))
                    .containsExactly(
                            new AlertRows.Event(
                                    id,
                                    id,
                                    id,
                                    "RESOLVED",
                                    start,
                                    end,
                                    "{}",
                                    "group",
                                    "rcagent",
                                    received,
                                    received,
                                    3,
                                    2,
                                    null));
        }
    }
}
