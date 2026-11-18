package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.mybatis.UuidTypeHandler;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.sql.*;
import java.time.Instant;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import static org.mockito.Mockito.*;

class VerificationPersistenceTest {
    /** JDBC double projects actual mapper SELECT columns from the migration's physical column order. */
    @Test void mappedRecordsSkipLeaseAndDeadlineColumns() throws Exception {
        var source = mock(DataSource.class);
        var conn = mock(Connection.class);
        when(source.getConnection()).thenReturn(conn);
        var cfg = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        cfg.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        String resource = "mappers/VerificationMapper.xml";
        try (var in = getClass().getClassLoader().getResourceAsStream(resource)) {
            new XMLMapperBuilder(in, cfg, resource, cfg.getSqlFragments()).parse();
        }
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
        var later = Timestamp.from(at.toInstant().plusSeconds(60));
        when(conn.prepareStatement(anyString())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            boolean action = sql.contains("FROM simulated_remediation");
            String physical = action ? "id,task_id,run_id,action,target,source_epoch,expected_revision,state,actor,confirmed_at,deadline_at,completed_at,receipt,failure"
                : "action_id,task_id,source_epoch,revision,window_start,window_end,evaluate_after,criteria,state,claim_token,claim_until,verdict,reason,observations,checked_at";
            Object[] values = action ? new Object[]{id,id,id,"RESTORE_MOCK_OUTPUT","orders",id,7L,"APPLIED","actor",at,later,at,"receipt-json","action-failure"}
                : new Object[]{id,id,id,8L,at,later,later,"criteria","COMPLETE",id,later,"SIMULATED_RECOVERED","checked","observed-json",at};
            var physicalColumns = List.of(physical.split(","));
            String selected = sql.substring(sql.indexOf("SELECT ")+7, sql.indexOf(" FROM ")).strip();
            var columns = selected.equals("*") ? physicalColumns : List.of(selected.split(","));
            var rs = mock(ResultSet.class); var md = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(md); when(md.getColumnCount()).thenReturn(columns.size());
            for (int i=0; i<columns.size(); i++) {
                String name=columns.get(i); Object value=values[physicalColumns.indexOf(name)];
                when(md.getColumnLabel(i+1)).thenReturn(name);
                when(md.getColumnType(i+1)).thenReturn(value instanceof Timestamp ? Types.TIMESTAMP : value instanceof UUID ? Types.OTHER : value instanceof Long ? Types.BIGINT : Types.VARCHAR);
                when(md.getColumnClassName(i+1)).thenReturn(value.getClass().getName());
                when(rs.getString(name)).thenReturn(value.toString());
                if(value instanceof UUID uuid) when(rs.getObject(name,UUID.class)).thenReturn(uuid);
                if(value instanceof Long number) when(rs.getLong(name)).thenReturn(number);
                if(value instanceof Timestamp time) when(rs.getTimestamp(name)).thenReturn(time);
            }
            when(rs.next()).thenReturn(true,false);
            var stmt=mock(PreparedStatement.class); when(stmt.execute()).thenReturn(true);
            when(stmt.getResultSet()).thenReturn(rs); when(stmt.getUpdateCount()).thenReturn(-1); return stmt;
        });
        try (var session = new SqlSessionFactoryBuilder().build(cfg).openSession(true)) {
            var mapper=session.getMapper(VerificationMapper.class);
            var action=mapper.unregistered(null).getFirst();
            assertThat(action.completedAt()).isEqualTo(at.toInstant()); assertThat(action.receipt()).isEqualTo("receipt-json");
            var verification=mapper.list(id).getFirst();
            assertThat(verification.verdict()).isEqualTo("SIMULATED_RECOVERED"); assertThat(verification.observations()).isEqualTo("observed-json");
            assertThat(verification.checkedAt()).isEqualTo(at.toInstant());
        }
    }
    @Test
    void mappingBindsWindowClaimAndCompletionFence() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try (var input =
                getClass().getClassLoader().getResourceAsStream("mappers/VerificationMapper.xml")) {
            new XMLMapperBuilder(
                            input,
                            config,
                            "mappers/VerificationMapper.xml",
                            config.getSqlFragments())
                    .parse();
        }
        var params = Map.of("token", UUID.randomUUID(), "task", UUID.randomUUID());
        String claim =
                config.getMappedStatement(VerificationMapper.class.getName() + ".claim")
                        .getBoundSql(params)
                        .getSql();
        assertThat(claim)
                .contains(
                        "state='WAITING'",
                        "evaluate_after<=clock_timestamp()",
                        "FOR UPDATE SKIP LOCKED LIMIT 1");
        String finish =
                config.getMappedStatement(VerificationMapper.class.getName() + ".finish")
                        .getBoundSql(params)
                        .getSql();
        assertThat(finish)
                .contains("state='CHECKING'", "claim_token=?", "claim_until>clock_timestamp()");
        String expire =
                config.getMappedStatement(VerificationMapper.class.getName() + ".expire")
                        .getBoundSql(params)
                        .getSql();
        assertThat(expire).contains("INSUFFICIENT_DATA", "CHECK_INTERRUPTED", "observations=NULL");
        assertThat(claim).contains("action_id,task_id,source_epoch,revision,window_start,window_end,evaluate_after,criteria,state,verdict,reason,observations,checked_at");
        String register =
                config.getMappedStatement(VerificationMapper.class.getName() + ".unregistered")
                        .getBoundSql(params)
                        .getSql();
        assertThat(register).contains("state='APPLIED'", "LIMIT 100", "actor,confirmed_at,completed_at,receipt,failure").doesNotContain("JOIN", "SELECT *");
        String registered =
                config.getMappedStatement(VerificationMapper.class.getName() + ".registered")
                        .getBoundSql(Map.of("ids", List.of(UUID.randomUUID(), UUID.randomUUID())))
                        .getSql();
        assertThat(registered).contains("action_id IN").doesNotContain("JOIN");
        String recheck =
                config.getMappedStatement(VerificationMapper.class.getName() + ".claimRecheck")
                        .getBoundSql(params)
                        .getSql();
        assertThat(recheck).contains("verdict=NULL,reason=NULL,observations=NULL,checked_at=NULL")
                .contains(
                        "task_id=?",
                        "action_id=?",
                        "state IN ('COMPLETE','WAITING')",
                        "evaluate_after<=clock_timestamp()");
    }
}
