package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

/**
 * Three workers sharing one database scale past the old cluster-wide cap of 2: different services
 * run in parallel, one service never exceeds its per-service cap, and a crashed lease is taken over.
 */
@Testcontainers
class TaskWorkerGlobalCapIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings =
            new SchedulingProperties(600, 2, 1, 0, 20, 56, 1, 1, WakeupMode.POLLING, true);

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;
    TaskMapper mapper;
    final List<TaskWorker> workers = new ArrayList<>();
    final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(16);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task CASCADE");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class);
        tasks = new MyBatisTaskStore(mapper, settings);
        var proxy = new org.springframework.aop.framework.ProxyFactory(new MyBatisExecutionStore(mapper, settings,io.rcagent.outbox.OutboundEventRecorder.noop()));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(ds),
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        engine = (MyBatisExecutionStore) proxy.getProxy();
    }

    @AfterEach
    void close() {
        release.countDown();
        workers.forEach(TaskWorker::stop);
        ds.close();
    }

    TaskWorker node(DiagnosticExecutor executor) {
        var execution = new TaskExecution(engine, executor);
        var maintenance = new LeaseMaintenance(execution, mapper, engine);
        var worker = new TaskWorker(settings, engine, execution, maintenance, null,
                Duration.ofMillis(200), Duration.ofMillis(200));
        workers.add(worker);
        return worker;
    }

    UUID enqueue(String service, String key) {
        return tasks.insertManual(new TaskView(UUID.randomUUID(), "s", service, Instant.EPOCH,
                Instant.EPOCH.plusSeconds(60), "QUEUED", "admin", Instant.now(), null), key, "digest-" + key).id();
    }

    void report(UUID run, UUID task) {
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content) VALUES (?,?,?)",
                run,
                task,
                "{\"verdict\":\"INSUFFICIENT_EVIDENCE\",\"summary\":\"fixture\",\"affectedServices\":[],"
                        + "\"causes\":[],\"observations\":[],\"missingData\":[\"fixture\"],"
                        + "\"uncertainties\":[],\"recommendations\":[]}");
    }

    int count(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    @Test
    void threeWorkersRunDifferentServicesInParallelWithoutExceedingAnyCap() throws Exception {
        int total = 9;
        for (int i = 0; i < total; i++) enqueue("svc-" + (i % 3), "k" + i);
        var runs = new ConcurrentHashMap<UUID, AtomicInteger>();
        var started = new CountDownLatch(3);
        DiagnosticExecutor executor = (id, run) -> {
            runs.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            report(run, id);
        };
        for (int i = 0; i < 3; i++) node(executor).start();

        assertThat(started.await(15, TimeUnit.SECONDS))
                .as("three services run concurrently, beyond the old cluster-wide cap of 2")
                .isTrue();
        for (int i = 0; i < 10; i++) {
            Thread.sleep(100);
            assertThat(count("SELECT count(*) FROM diagnosis_task WHERE status='RUNNING'"))
                    .as("per-service cap 1 across three services")
                    .isLessThanOrEqualTo(3);
            assertThat(count("SELECT count(*) FROM (SELECT service FROM diagnosis_task WHERE status='RUNNING'"
                    + " GROUP BY service HAVING count(*)>1) duplicate_running"))
                    .as("one faulting service is diagnosed once")
                    .isZero();
        }
        assertThat(count("SELECT count(DISTINCT service) FROM diagnosis_task WHERE status='RUNNING'"))
                .as("all three services are making progress at the same time")
                .isEqualTo(3);

        release.countDown();
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(
                () -> count("SELECT count(*) FROM diagnosis_task WHERE status='COMPLETED'") == total);
        assertThat(runs).hasSize(total);
        assertThat(runs.values()).allMatch(n -> n.get() == 1);
    }

    @Test
    void aLiveWorkerTakesOverAnExpiredLeaseFromACrashedClaim() throws Exception {
        UUID task = enqueue("svc-crash", "crash");
        var crashed = engine.claimBatch(1).getFirst();
        assertThat(crashed.taskId()).isEqualTo(task);
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()-interval '1 second' WHERE id=?", task);

        var executed = new CountDownLatch(1);
        node((id, run) -> {
            report(run, id);
            executed.countDown();
        }).start();

        assertThat(executed.await(15, TimeUnit.SECONDS)).isTrue();
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(
                () -> count("SELECT count(*) FROM diagnosis_task WHERE status='COMPLETED'") == 1);
        assertThat(count("SELECT count(*) FROM diagnosis_task WHERE attempts=2")).isOne();
    }
}
