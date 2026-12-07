package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.agent.store.AgentAttemptsMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.TaskAttemptsService;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.UUID;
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

import static org.assertj.core.api.Assertions.assertThat;

/** Lease, timeout and attempts of a running task come from the version pinned at claim time. */
@Testcontainers
class RuntimeConfigPinningIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings =
            new SchedulingProperties(600, 4, 1, 0, 8, 56, 5, 10, WakeupMode.POLLING, true);

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;
    RuntimeConfigStore configs;
    TaskAttemptsService attempts;
    AgentLeaseMapper leases;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE");
        db.execute("DELETE FROM runtime_config WHERE version > 1");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"), new ClassPathResource("mappers/RuntimeConfigMapper.xml"),
                new ClassPathResource("mappers/AgentAttemptsMapper.xml"), new ClassPathResource("mappers/AgentLeaseMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var mapper = session.getMapper(TaskMapper.class);
        tasks = new MyBatisTaskStore(mapper, settings);
        var proxy = new org.springframework.aop.framework.ProxyFactory(new MyBatisExecutionStore(mapper, settings,io.rcagent.outbox.OutboundEventRecorder.noop()));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds),
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        engine = (MyBatisExecutionStore) proxy.getProxy();
        configs = new RuntimeConfigStore(session.getMapper(RuntimeConfigMapper.class));
        attempts = new TaskAttemptsService(session.getMapper(AgentAttemptsMapper.class));
        leases = session.getMapper(AgentLeaseMapper.class);
    }

    @AfterEach
    void close() {
        ds.close();
    }

    RunIdentity claimOne(String key) {
        return claimOne("orders", key);
    }

    RunIdentity claimOne(String service, String key) {
        tasks.insertManual(new TaskView(UUID.randomUUID(), "s", service, Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                "QUEUED", "admin", Instant.now(), null), key, "d" + key);
        return engine.claimBatch(1).getFirst();
    }

    @Test
    void claimAlwaysPinsAVersionBecauseBaselineSeedsVersionOne() {
        var run = claimOne("seed");
        assertThat(configs.forTask(run.taskId()).version()).isEqualTo(1);
    }

    @Test
    void heartbeatAndTimeoutKeepUsingPinnedValuesAfterNewVersionIsPublished() {
        var run = claimOne("pinned");
        configs.publish(new RuntimeParameters(30, 60, 1), "admin");
        // 400 s into execution: beyond v2's 60 s and the node's 300 s timeout, within v1's pinned 600 s.
        db.update("UPDATE diagnosis_task SET started_at=clock_timestamp()-interval '400 seconds',lease_until=clock_timestamp()+interval '5 seconds' WHERE id=?", run.taskId());

        assertThat(engine.heartbeat(run.taskId(), run.runId())).as("pinned v1 timeout (600 s) still allows it").isTrue();
        assertThat(db.queryForObject(
                "SELECT lease_until>clock_timestamp()+interval '50 seconds' AND lease_until<clock_timestamp()+interval '120 seconds' FROM diagnosis_task WHERE id=?",
                Boolean.class, run.taskId())).as("renewed by v1's 60 s lease, not v2's 30 s or the node's 300 s").isTrue();

        var next = claimOne("gateway", "after");
        assertThat(configs.forTask(next.taskId()).version()).isEqualTo(2);
    }

    @Test
    void liveLeaseFenceReadsThePinnedTimeoutInsteadOfTheNodeYaml() {
        var first = claimOne("fence-v1");
        configs.publish(new RuntimeParameters(60, 60, 3), "admin");
        // 400 s into execution: beyond v2's 60 s but within v1's pinned 600 s.
        db.update("UPDATE diagnosis_task SET started_at=clock_timestamp()-interval '400 seconds',"
                + " lease_until=clock_timestamp()+interval '5 seconds' WHERE id=?", first.taskId());
        assertThat(leases.active(first.taskId(), first.runId()))
                .as("the fence reads the pinned v1 timeout instead of the latest version")
                .contains(first.taskId());

        var second = claimOne("gateway", "fence-v2");
        db.update("UPDATE diagnosis_task SET started_at=clock_timestamp()-interval '61 seconds',"
                + " lease_until=clock_timestamp()+interval '5 seconds' WHERE id=?", second.taskId());
        assertThat(leases.active(second.taskId(), second.runId()))
                .as("the same code rejects 61 s under v2's pinned 60 s")
                .isEmpty();
    }

    @Test
    void attemptViewReportsTheSamePinnedValuesUsedForClaiming() {
        var run = claimOne("attempt-view");
        configs.publish(new RuntimeParameters(30, 60, 1), "admin");

        var view = attempts.view(run.taskId());
        assertThat(view.maxAttempts()).as("pinned v1 attempts, not the node default or v2").isEqualTo(3);
        assertThat(view.attemptTimeoutSeconds()).as("pinned v1 timeout, not v2").isEqualTo(600);
    }
}
