package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Events are pushed in (xid, id) order, only below the snapshot xmin, so the pushed prefix never changes. */
@Testcontainers
class SseXidWatermarkIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    HikariDataSource ds;
    JdbcTemplate db;
    AgentEventMapper mapper;
    UUID task;
    UUID run = UUID.randomUUID();

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(4);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE");
        task = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at)"
                + " VALUES (?,?,?,now(),now()+interval '1 minute','admin',now(),'ALERT',clock_timestamp()+interval '10 minutes')",
                task, "symptom", "orders");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/AgentEventMapper.xml"));
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(AgentEventMapper.class);
    }

    @AfterEach
    void close() {
        ds.close();
    }

    private Connection open() throws Exception {
        var c = pg.createConnection("");
        c.setAutoCommit(false);
        return c;
    }

    private void insert(Connection c, String summary) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO agent_event(task_id,run_id,type,summary) VALUES (?,?,'TOOL_STARTED',?)")) {
            ps.setObject(1, task);
            ps.setObject(2, run);
            ps.setString(3, summary);
            ps.executeUpdate();
        }
    }

    private void assignXid(Connection c) throws Exception {
        try (var s = c.createStatement()) {
            s.execute("SELECT pg_current_xact_id()");
        }
    }

    private List<String> drain(long[] cursor) {
        var seen = new ArrayList<String>();
        for (;;) {
            var page = mapper.events(task, cursor[0], cursor[1]);
            if (page.isEmpty()) return seen;
            for (var e : page) {
                seen.add(e.summary());
                cursor[0] = e.xid();
                cursor[1] = e.id();
            }
        }
    }

    @Test
    void outOfOrderCommitsNeverSkipOrRepeatEventsAndUncommittedPrefixIsHeldBack() throws Exception {
        try (var slow = open(); var fast = open()) {
            assignXid(slow); // slow gets the smaller xid but will insert (and commit) last
            insert(fast, "fast"); // smaller event id, larger xid
            fast.commit();
            var cursor = new long[] {0, 0};
            // slow's xid is still in progress, so the watermark must hold back the committed fast event.
            assertThat(drain(cursor)).isEmpty();
            insert(slow, "slow"); // larger event id, smaller xid
            slow.commit();
            // (xid, id) order delivers slow first although its id is larger; id order would skip it.
            assertThat(drain(cursor)).containsExactly("slow", "fast");
            assertThat(drain(cursor)).isEmpty();
        }
    }

    @Test
    void resumingFromACursorContinuesWithoutLossOrDuplicates() throws Exception {
        for (int i = 1; i <= 5; i++) db.update("INSERT INTO agent_event(task_id,run_id,type,summary) VALUES (?,?,'TOOL_STARTED',?)", task, run, "e" + i);
        var first = mapper.events(task, 0, 0);
        assertThat(first).extracting(AgentEventMapper.Event::summary).containsExactly("e1", "e2", "e3", "e4", "e5");
        var third = first.get(2);
        var resumed = mapper.events(task, third.xid(), third.id());
        assertThat(resumed).extracting(AgentEventMapper.Event::summary).containsExactly("e4", "e5");
    }
}
