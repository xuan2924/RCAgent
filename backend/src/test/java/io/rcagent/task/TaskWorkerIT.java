package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.awaitility.Awaitility;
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

/** Worker behaviour above the store: NOTIFY wake-up, virtual-thread execution, independent heartbeat. */
@Testcontainers
class TaskWorkerIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings = SchedulingProperties.defaults();
    static final Duration NEVER_POLL = Duration.ofMinutes(10);

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;
    LeaseMaintenance maintenance;
    TaskWorker worker;
    CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(10);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE"); db.execute("DELETE FROM runtime_config WHERE version > 1");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class);
        tasks = new MyBatisTaskStore(mapper, settings);
        engine = new MyBatisExecutionStore(mapper, settings,io.rcagent.outbox.OutboundEventRecorder.noop());
        maintenance = null;
        this.mapper = mapper;
    }

    TaskMapper mapper;

    @AfterEach
    void close() {
        release.countDown();
        if (worker != null) worker.stop();
        ds.close();
    }

    UUID enqueue(String key) {
        var task = new TaskView(UUID.randomUUID(), "symptom", "orders", Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                "QUEUED", "admin", Instant.now(), null);
        return tasks.insertManual(task, key, "digest-" + key).id();
    }

    TaskWorker worker(DiagnosticExecutor executor, Duration heartbeat) {
        var execution = new TaskExecution(engine, executor);
        maintenance = new LeaseMaintenance(execution, mapper, engine, settings);
        worker = new TaskWorker(settings, engine, execution, maintenance, ds, NEVER_POLL, heartbeat);
        return worker;
    }

    @Test
    void newTaskIsClaimedImmediatelyOnVirtualThreadWithoutWaitingForPollInterval() throws Exception {
        var started = new CountDownLatch(1);
        var virtual = new AtomicBoolean();
        worker((id, run) -> {
            virtual.set(Thread.currentThread().isVirtual());
            started.countDown();
        }, Duration.ofMinutes(1)).start();

        enqueue("wake");

        assertThat(started.await(5, TimeUnit.SECONDS)).as("claimed via NOTIFY, not the 10 minute poll").isTrue();
        assertThat(virtual).isTrue();
    }

    @Test
    void heartbeatKeepsRenewingWhileTheExecutorIsBlocked() throws Exception {
        var started = new CountDownLatch(1);
        worker((id, run) -> {
            started.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, Duration.ofMillis(200)).start();

        UUID id = enqueue("beat");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()+interval '5 seconds' WHERE id=?", id);

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> db.queryForObject(
                "SELECT lease_until>clock_timestamp()+interval '30 seconds' FROM diagnosis_task WHERE id=?", Boolean.class, id));
        assertThat(db.queryForObject("SELECT status FROM diagnosis_task WHERE id=?", String.class, id)).isEqualTo("RUNNING");
    }
}
