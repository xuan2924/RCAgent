package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import java.time.*;
import java.util.*;

import static io.rcagent.alert.AlertArrivalOrderTest.*;

/**
 * I5 against a real PostgreSQL: repeated, reordered, split and merged deliveries must archive the same state.
 *
 * <p>Compared: alert/event status and times, created/last received time. `deliveries` counts received deliveries
 * (a repeat adds to it). Task links (task_id) are compared only for repeats and reorders of independent firings;
 * merged versus split batches link differently by design (ADR 0010): a firing and a resolved in one request is
 * archived only, while a firing arriving first in its own request opens a task.
 */
@Testcontainers
class AlertArrivalOrderIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    static final class MutableClock extends Clock {
        Instant now = NOW;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    record Env(HikariDataSource ds, JdbcTemplate db, AlertIngestion ingestion, MutableClock clock) {}

    Env env() {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        try {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            var config = new org.apache.ibatis.session.Configuration();
            config.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(config);
            factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"), new ClassPathResource("mappers/AlertMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var store = new MyBatisAlertStore(session.getMapper(AlertMapper.class),
                    new MyBatisTaskStore(session.getMapper(TaskMapper.class), SchedulingProperties.defaults()));
            var clock = new MutableClock();
            var ingestion = new AlertIngestion(new AlertNormalizer(new ObjectMapper(), "primary"),
                    new AlertPlanner(new AlertTaskPolicy(), Duration.ofMinutes(15), UUID::randomUUID),
                    store, new TransactionTemplate(new DataSourceTransactionManager(ds)), clock);
            var db = new JdbcTemplate(ds);
            // Throwaway container: clear everything the previous scenario wrote.
            db.execute("TRUNCATE task_alert_context, alert_event, alert_record, alert_group, diagnosis_task CASCADE");
            return new Env(ds, db, ingestion, clock);
        } catch (Exception e) {
            ds.close();
            throw new IllegalStateException(e);
        }
    }

    static List<Map<String, Object>> archived(JdbcTemplate db) {
        var rows = new ArrayList<Map<String, Object>>();
        rows.addAll(db.queryForList("SELECT id,status,starts_at_nanos,ends_at_nanos,created_at,last_received_at FROM alert_record ORDER BY id"));
        rows.addAll(db.queryForList("SELECT id,alert_id,status,starts_at_nanos,ends_at_nanos,first_received_at,last_received_at FROM alert_event ORDER BY id"));
        return rows;
    }

    static Map<String, Long> deliveries(JdbcTemplate db) {
        var m = new TreeMap<String, Long>();
        db.query("SELECT id,deliveries FROM alert_event", rs -> { m.put(rs.getString(1), rs.getLong(2)); });
        return m;
    }

    static List<String> taskShape(JdbcTemplate db) {
        return db.queryForList("SELECT string_agg(event_id,',' ORDER BY event_id) FROM task_alert_context GROUP BY task_id ORDER BY 1", String.class);
    }

    static int taskCount(JdbcTemplate db) {
        return db.queryForObject("SELECT count(*) FROM diagnosis_task", Integer.class);
    }

    @Test
    void repeatedDeliveriesOnlyAddToDeliveriesAndNeverChangeLinks() {
        try (var env = env().ds()) {
            var e = env(env);
            var sequence = List.of(A_FIRING, A_RESOLVED, B_FIRING, C_RESOLVED);
            sequence.forEach(a -> e.ingestion().accept(hook(a)));
            var state = archived(e.db());
            var shape = taskShape(e.db());
            var tasks = taskCount(e.db());
            var once = deliveries(e.db());
            assertThat(once.values()).containsOnly(1L);
            sequence.forEach(a -> e.ingestion().accept(hook(a)));
            sequence.forEach(a -> e.ingestion().accept(hook(a)));
            assertThat(archived(e.db())).isEqualTo(state);
            assertThat(taskShape(e.db())).isEqualTo(shape);
            assertThat(taskCount(e.db())).isEqualTo(tasks);
            once.forEach((id, n) -> assertThat(deliveries(e.db()).get(id)).as("deliveries received for %s", id).isEqualTo(3L));
        }
    }

    @Test
    void reorderedDeliveriesArchiveTheSameStateAndIndependentFiringsKeepTheirLinks() {
        var all = List.of(A_FIRING, A_RESOLVED, A_REOPEN, B_FIRING, C_RESOLVED);
        var reversed = new ArrayList<>(all);
        Collections.reverse(reversed);
        var rotated = new ArrayList<>(all);
        Collections.rotate(rotated, 2);
        List<Map<String, Object>> expected = null;
        for (var order : List.of(all, reversed, rotated)) {
            try (var ds = env().ds()) {
                var e = env(ds);
                order.forEach(a -> e.ingestion().accept(hook(a)));
                assertThat(deliveries(e.db()).values()).containsOnly(1L);
                if (expected == null) expected = archived(e.db());
                else assertThat(archived(e.db())).as("order %s", order).isEqualTo(expected);
            }
        }
        // Independent firings: the same events share a task in every order.
        List<String> shape = null;
        for (var order : List.of(List.of(B_FIRING, D_FIRING, E_FIRING), List.of(E_FIRING, D_FIRING, B_FIRING), List.of(D_FIRING, E_FIRING, B_FIRING))) {
            try (var ds = env().ds()) {
                var e = env(ds);
                order.forEach(a -> e.ingestion().accept(hook(a)));
                assertThat(taskCount(e.db())).isEqualTo(3);
                if (shape == null) shape = taskShape(e.db());
                else assertThat(taskShape(e.db())).isEqualTo(shape);
            }
        }
    }

    @Test
    void splitAndMergedBatchesArchiveTheSameStateWhileTaskLinksMayDifferByDesign() {
        var all = List.of(A_FIRING, A_FIRING, A_RESOLVED, A_REOPEN, B_FIRING, C_RESOLVED);
        List<Map<String, Object>> state;
        Map<String, Long> counts;
        try (var ds = env().ds()) {
            var e = env(ds);
            all.forEach(a -> e.ingestion().accept(hook(a)));
            state = archived(e.db());
            counts = deliveries(e.db());
        }
        assertThat(counts.values()).containsExactlyInAnyOrder(2L, 1L, 1L, 1L, 1L);
        try (var ds = env().ds()) {
            var e = env(ds);
            e.ingestion().accept(hook(all));
            assertThat(archived(e.db())).isEqualTo(state);
            assertThat(deliveries(e.db())).isEqualTo(counts);
        }
        try (var ds = env().ds()) {
            var e = env(ds);
            e.ingestion().accept(hook(all.subList(0, 3)));
            e.ingestion().accept(hook(all.subList(3, 6)));
            assertThat(archived(e.db())).isEqualTo(state);
            assertThat(deliveries(e.db())).isEqualTo(counts);
        }
        // task_id is intentionally not compared here (ADR 0010).
    }

    @Test
    void receiveTimesKeepFirstAndLatestDelivery() {
        try (var ds = env().ds()) {
            var e = env(ds);
            e.clock().now = NOW;
            e.ingestion().accept(hook(A_FIRING));
            e.clock().now = NOW.plusSeconds(5);
            e.ingestion().accept(hook(A_FIRING));
            var event = e.db().queryForMap("SELECT first_received_at,last_received_at,deliveries FROM alert_event");
            assertThat(((java.sql.Timestamp) event.get("first_received_at")).toInstant()).isEqualTo(NOW);
            assertThat(((java.sql.Timestamp) event.get("last_received_at")).toInstant()).isEqualTo(NOW.plusSeconds(5));
            assertThat(event.get("deliveries")).isEqualTo(2L);
            var alert = e.db().queryForMap("SELECT created_at,last_received_at FROM alert_record");
            assertThat(((java.sql.Timestamp) alert.get("created_at")).toInstant()).isEqualTo(NOW);
            // A repeat of a known event only touches the event row; the alert row moves on a delivery that brings a new event.
            assertThat(((java.sql.Timestamp) alert.get("last_received_at")).toInstant()).isEqualTo(NOW);
            e.clock().now = NOW.plusSeconds(10);
            e.ingestion().accept(hook(A_RESOLVED));
            var moved = e.db().queryForMap("SELECT created_at,last_received_at FROM alert_record");
            assertThat(((java.sql.Timestamp) moved.get("created_at")).toInstant()).isEqualTo(NOW);
            assertThat(((java.sql.Timestamp) moved.get("last_received_at")).toInstant()).isEqualTo(NOW.plusSeconds(10));
        }
    }

    private Env env(HikariDataSource ds) {
        // The datasource is already migrated and the tables truncated by env(); rebuild a handle on the same pool.
        return rebuild(ds);
    }

    private Env rebuild(HikariDataSource ds) {
        try {
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler());
            var config = new org.apache.ibatis.session.Configuration();
            config.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(config);
            factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"), new ClassPathResource("mappers/AlertMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var store = new MyBatisAlertStore(session.getMapper(AlertMapper.class),
                    new MyBatisTaskStore(session.getMapper(TaskMapper.class), SchedulingProperties.defaults()));
            var clock = new MutableClock();
            var ingestion = new AlertIngestion(new AlertNormalizer(new ObjectMapper(), "primary"),
                    new AlertPlanner(new AlertTaskPolicy(), Duration.ofMinutes(15), UUID::randomUUID),
                    store, new TransactionTemplate(new DataSourceTransactionManager(ds)), clock);
            return new Env(ds, new JdbcTemplate(ds), ingestion, clock);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
