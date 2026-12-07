package io.rcagent.task;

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
import java.util.UUID;

import javax.sql.DataSource;

/** Runs real MyBatis mappings against a JDBC protocol double, not a PostgreSQL integration test. */
class TaskMapperTest {
    private final UUID id = UUID.fromString("2c613a2a-54cd-461c-998a-045d1832715b");
    private final UUID token = UUID.fromString("36300e09-9e67-48d1-ab63-eb4c6cd3aa81");
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);

    private SqlSession session() throws Exception {
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(connection.getAutoCommit()).thenReturn(true);
        var configuration =
                new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        var resource = "mappers/TaskMapper.xml";
        try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertThat(input).isNotNull();
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments())
                    .parse();
        }
        return new SqlSessionFactoryBuilder().build(configuration).openSession(true);
    }

    @Test
    void createBindsUntrustedContentAndNativeUuidWithoutSqlInterpolation() throws Exception {
        when(statement.getUpdateCount()).thenReturn(1);
        try (var session = session()) {
            Instant start = Instant.parse("2026-01-01T00:00:00Z");
            var task =
                    new TaskView(
                            id,
                            "'; DROP TABLE diagnosis_task; --",
                            "orders",
                            start,
                            start.plusSeconds(60),
                            "QUEUED",
                            "admin",
                            start,
                            null);
            assertThat(session.getMapper(TaskMapper.class).insertManual(TaskInputSnapshot.capture(task,java.util.List.of()),"key","digest",600)).isEqualTo(1);
            verify(statement).setObject(1, id, Types.OTHER);
            verify(statement).setString(2, task.symptom());
            verify(statement).setTimestamp(4, Timestamp.from(start));
            verify(connection).prepareStatement(argThat(sql -> !sql.contains(task.symptom())));
        }
    }

    @Test
    void bulkCreationBindsAlertInputsAndDeadlineWithoutNotification() throws Exception {
        when(statement.getUpdateCount()).thenReturn(2);
        UUID second = UUID.randomUUID();
        Instant time = Instant.parse("2026-01-01T00:00:00Z");
        var tasks =
                java.util.List.of(
                        new TaskView(
                                id,
                                "untrusted ' symptom",
                                "orders",
                                time,
                                time.plusSeconds(60),
                                "QUEUED",
                                "system:alertmanager",
                                time,
                                null),
                        new TaskView(
                                second,
                                "another alert",
                                "gateway",
                                time,
                                time.plusSeconds(60),
                                "QUEUED",
                                "system:alertmanager",
                                time,
                                null));
        try (var session = session()) {
            var inputs=tasks.stream().map(task -> TaskInputSnapshot.capture(task,java.util.List.of())).toList();
            assertThat(session.getMapper(TaskMapper.class).insertMany(inputs,600)).isEqualTo(2);
            verify(statement).setString(9,inputs.getFirst().snapshot());
            verify(statement).setString(10,inputs.getFirst().digest());
            verify(statement).setInt(11, 3);
            verify(statement).setObject(13, second, Types.OTHER);
            var sql = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(connection).prepareStatement(sql.capture());
            assertThat(sql.getAllValues())
                    .noneMatch(value -> value.contains("untrusted ' symptom"));
            assertThat(sql.getAllValues())
                    .anyMatch(
                            value ->
                                    value.contains("queue_deadline_at") && value.contains("'ALERT'") && !value.contains("task_outbox"));
        }
    }

    @Test
    void cancellationPreservesUncertainSideEffects() throws Exception {
        try (var session = session()) {
            session.getMapper(TaskMapper.class).cancel(id);
            verify(connection).prepareStatement(argThat(sql -> sql.contains("WHEN NOT replay_safe THEN 'NEEDS_ATTENTION'") && sql.contains("SIDE_EFFECT_UNCERTAIN")));
        }
    }

    @Test
    void claimRanksQueuedRowsPerServiceAndBindsTheFence() throws Exception {
        when(statement.getUpdateCount()).thenReturn(-1);
        try (var session = session()) {
            assertThat(session.getMapper(TaskMapper.class).claimBatch(2, 1, java.util.List.of("orders"))).isEmpty();
            var sql = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(connection).prepareStatement(sql.capture());
            String text = sql.getValue().replaceAll("\\s+", " ");
            assertThat(text)
                    .contains("row_number() OVER (PARTITION BY l.service", "slot <= ?", "FOR UPDATE OF d SKIP LOCKED");
            verify(statement).setString(1, "orders");
            verify(statement).setString(2, "orders");
            verify(statement).setInt(3, 1);
            verify(statement).setInt(4, 2);
        }
    }

    @Test
    void listBindsOptionalFiltersAsParametersInsteadOfInterpolatingThem() throws Exception {
        when(statement.getUpdateCount()).thenReturn(-1);
        try (var session = session()) {
            session.getMapper(TaskMapper.class)
                    .list(new TaskQuery(null, 20, "orders", "QUEUED", "ALERT"));
            var sql = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(connection).prepareStatement(sql.capture());
            String text = sql.getValue().replaceAll("\\s+", " ");
            assertThat(text).contains("service=?", "status=?", "source_type=?", "LIMIT ?");
            verify(statement).setString(1, "orders");
            verify(statement).setString(2, "QUEUED");
            verify(statement).setString(3, "ALERT");
            verify(statement).setInt(4, 20);
        }
    }

    @Test
    void renewalScansOnlyRunningLeaseTokens() throws Exception {
        // -1 is MyBatis's "no more result sets" marker; the default 0 loops forever on a mock.
        when(statement.getUpdateCount()).thenReturn(-1);
        try (var session = session()) {
            session.getMapper(TaskMapper.class).renewActive(java.util.Set.of(token));
            var sql = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(connection).prepareStatement(sql.capture());
            String text = sql.getValue().replaceAll("\\s+", " ");
            assertThat(text).contains("WHERE lease_token IN");
            assertThat(countOccurrences(text, "status='RUNNING'"))
                    .as("the token subquery must also restrict to RUNNING so the partial index applies")
                    .isGreaterThanOrEqualTo(2);
        }
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void readsTaskProjectionWithUtcTimeNativeUuidAndNullFailure() throws Exception {
        var result = mock(ResultSet.class);
        var metadata = mock(ResultSetMetaData.class);
        String[] columns = {
            "id",
            "symptom",
            "service",
            "window_start",
            "window_end",
            "status",
            "created_by",
            "created_at",
            "failure"
        };
        when(statement.execute()).thenReturn(true);
        when(statement.getResultSet()).thenReturn(result);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(result.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnCount()).thenReturn(columns.length);
        for (int i = 0; i < columns.length; i++) {
            when(metadata.getColumnLabel(i + 1)).thenReturn(columns[i]);
            when(metadata.getColumnType(i + 1)).thenReturn(Types.VARCHAR);
            when(metadata.getColumnClassName(i + 1)).thenReturn(String.class.getName());
        }
        when(result.next()).thenReturn(true, false);
        when(result.getObject("id", UUID.class)).thenReturn(id);
        when(result.getString("symptom")).thenReturn("超时");
        when(result.getString("service")).thenReturn("orders");
        when(result.getString("status")).thenReturn("QUEUED");
        when(result.getString("created_by")).thenReturn("admin");
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        when(result.getTimestamp("window_start")).thenReturn(Timestamp.from(start));
        when(result.getTimestamp("window_end")).thenReturn(Timestamp.from(start.plusSeconds(60)));
        when(result.getTimestamp("created_at")).thenReturn(Timestamp.from(start));
        try (var session = session()) {
            assertThat(session.getMapper(TaskMapper.class).find(id))
                    .contains(
                            new TaskView(
                                    id,
                                    "超时",
                                    "orders",
                                    start,
                                    start.plusSeconds(60),
                                    "QUEUED",
                                    "admin",
                                    start,
                                    null));
        }
    }

    @Test
    void mapperCanBindNullFailureOnCompletion() throws Exception {
        when(statement.getUpdateCount()).thenReturn(1);
        try (var session = session()) {
            assertThat(
                            session.getMapper(TaskMapper.class)
                                    .finish(id, token, "COMPLETED", null))
                    .isEqualTo(1);
            verify(statement).setNull(2, Types.VARCHAR);
        }
    }
}
