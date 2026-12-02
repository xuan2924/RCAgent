package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Duration;
import java.time.Instant;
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

/** Two worker nodes sharing one database must never run more than maxActiveRuns tasks globally. */
@Testcontainers
class TaskWorkerGlobalCapIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings = SchedulingProperties.defaults();

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;
    TaskMapper mapper;
    TaskWorker one;
    TaskWorker two;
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
        if (one != null) one.stop();
        if (two != null) two.stop();
        ds.close();
    }

    TaskWorker node(DiagnosticExecutor executor) {
        var execution = new TaskExecution(engine, executor);
        var maintenance = new LeaseMaintenance(execution, mapper, engine, settings);
        return new TaskWorker(settings, engine, execution, maintenance, ds, Duration.ofMinutes(10), Duration.ofSeconds(5));
    }

    @Test
    void twoWorkersNeverExceedGlobalCapAndEachTaskRunsExactlyOnce() throws Exception {
        int total = 6;
        for (int i = 0; i < total; i++)
            tasks.insertManual(new TaskView(UUID.randomUUID(), "s", "orders", Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                    "QUEUED", "admin", Instant.now(), null), "k" + i, "d" + i);
        var runs = new ConcurrentHashMap<UUID, AtomicInteger>();
        var started = new CountDownLatch(settings.maxActiveRuns());
        DiagnosticExecutor executor = (id, run) -> {
            runs.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // I2: a run may be published COMPLETED only after its own report exists. This fake
            // executor models a successful diagnosis by persisting that report before returning.
            db.update(
                    "INSERT INTO agent_report(run_id,task_id,content) VALUES (?,?,?)",
                    run,
                    id,
                    "{\"verdict\":\"INSUFFICIENT_EVIDENCE\",\"summary\":\"fixture\",\"affectedServices\":[],"
                            + "\"causes\":[],\"observations\":[],\"missingData\":[\"fixture\"],"
                            + "\"uncertainties\":[],\"recommendations\":[]}");
        };
        one = node(executor);
        two = node(executor);
        one.start();
        two.start();

        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        // Give both nodes ample time to over-claim before sampling the global state.
        for (int i = 0; i < 10; i++) {
            Thread.sleep(200);
            assertThat(db.queryForObject("SELECT count(*) FROM diagnosis_task WHERE status='RUNNING'", Integer.class))
                    .isLessThanOrEqualTo(settings.maxActiveRuns());
        }
        release.countDown();
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> db.queryForObject(
                "SELECT count(*) FROM diagnosis_task WHERE status='COMPLETED'", Integer.class) == total);
        assertThat(runs).hasSize(total);
        assertThat(runs.values()).allMatch(n -> n.get() == 1);
    }
}
