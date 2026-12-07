package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.outbox.OutboundEventRecorder;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Real PostgreSQL proves the orphan sweep SQL: expired PENDING/APPROVED rows become EXPIRED,
 * abandoned CONSUMED rows become UNCERTAIN, and rows inside their window are never touched.
 */
@Testcontainers
class RemediationSweepIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    HikariDataSource ds;
    JdbcTemplate db;
    RecordingEvents events;
    RemediationRequestStore store;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE outbound_event, remediation_request, agent_report, diagnosis_task CASCADE");
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,completed_run)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'COMPLETED','operator',clock_timestamp(),?)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at) VALUES (?,?,'{}',clock_timestamp())",
                run,
                task);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/RemediationRequestMapper.xml"));
        var mapper =
                new SqlSessionTemplate(factory.getObject())
                        .getMapper(RemediationRequestMapper.class);
        events = new RecordingEvents();
        store = new RemediationRequestStore(mapper, events);
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void expiredApprovalsAndAbandonedDispatchesAreAdvancedWithAuditEvents() {
        UUID pending = insert("PENDING", "clock_timestamp()-interval '1 minute'", null);
        UUID approved = insert("APPROVED", "clock_timestamp()-interval '1 minute'", null);
        UUID consumed = insert("CONSUMED", "clock_timestamp()+interval '10 minutes'",
                "clock_timestamp()-interval '5 minutes'");
        UUID pendingFuture = insert("PENDING", "clock_timestamp()+interval '10 minutes'", null);
        UUID consumedFresh = insert("CONSUMED", "clock_timestamp()+interval '10 minutes'",
                "clock_timestamp()");

        assertThat(store.expireOverdue(10)).isEqualTo(2);
        assertThat(store.reconcileStaleConsumed(60, 10)).isOne();

        assertThat(state(pending)).isEqualTo("EXPIRED");
        assertThat(state(approved)).isEqualTo("EXPIRED");
        assertThat(state(consumed)).isEqualTo("UNCERTAIN");
        assertThat(failure(consumed)).isEqualTo("CONSUMED_TIMEOUT");
        assertThat(state(pendingFuture)).isEqualTo("PENDING");
        assertThat(state(consumedFresh)).isEqualTo("CONSUMED");
        assertThat(events.types)
                .containsExactlyInAnyOrder(
                        "REMEDIATION_EXPIRED",
                        "REMEDIATION_EXPIRED",
                        "REMEDIATION_DISPATCH_UNCERTAIN");
        assertThat(events.payloads)
                .filteredOn(
                        payload ->
                                payload instanceof java.util.Map<?, ?> map
                                        && "UNCERTAIN".equals(map.get("state")))
                .singleElement()
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("failure", "CONSUMED_TIMEOUT");
    }

    @Test
    void repeatedSweepsAreIdempotentBecauseOnlyNonTerminalRowsAreSelected() {
        insert("PENDING", "clock_timestamp()-interval '1 minute'", null);
        insert("CONSUMED", "clock_timestamp()+interval '10 minutes'",
                "clock_timestamp()-interval '5 minutes'");

        assertThat(store.expireOverdue(10)).isOne();
        assertThat(store.reconcileStaleConsumed(60, 10)).isOne();
        assertThat(store.expireOverdue(10)).isZero();
        assertThat(store.reconcileStaleConsumed(60, 10)).isZero();
        assertThat(events.types).hasSize(2);
    }

    private UUID insert(String state, String deadline, String consumedAt) {
        UUID request = UUID.randomUUID();
        db.update(
                "INSERT INTO remediation_request(id,task_id,run_id,action,parameters,fingerprint,state,"
                        + "requested_by,requested_at,decided_by,deadline_at,consumed_at)"
                        + " VALUES (?,?,?,'EXPAND_DB_POOL','{\"service\":\"orders\"}'::jsonb,?,?,"
                        + " 'operator',clock_timestamp()-interval '2 minutes',?,"
                        + deadline
                        + ","
                        + (consumedAt == null ? "NULL" : consumedAt)
                        + ")",
                request,
                task,
                run,
                "a".repeat(64),
                state,
                "APPROVED".equals(state) || "CONSUMED".equals(state) ? "approver" : null);
        return request;
    }

    private String state(UUID request) {
        return db.queryForObject(
                "SELECT state FROM remediation_request WHERE id=?", String.class, request);
    }

    private String failure(UUID request) {
        return db.queryForObject(
                "SELECT failure FROM remediation_request WHERE id=?", String.class, request);
    }

    private static final class RecordingEvents implements OutboundEventRecorder {
        final List<String> types = new ArrayList<>();
        final List<Object> payloads = new ArrayList<>();

        @Override
        public UUID record(
                String aggregateType, String aggregateId, String eventType, Object payload) {
            types.add(eventType);
            payloads.add(payload);
            return UUID.randomUUID();
        }

        @Override
        public void reportPublished(UUID task, UUID run) {
            types.add("REPORT_PUBLISHED");
        }
    }
}
