package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

/** Concurrent workers must never receive the same task, and must not serialize on a global lock. */
@Testcontainers
class SkipLockedClaimIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings =
            new SchedulingProperties(600, 4, 1, 0, 8, 56, 5, 10, WakeupMode.POLLING, true);

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;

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
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class);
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
        ds.close();
    }

    @Test
    void concurrentBatchClaimsNeverReturnTheSameTaskTwice() throws Exception {
        int total = 40;
        for (int i = 0; i < total; i++) {
            var task = new TaskView(UUID.randomUUID(), "symptom", "svc-" + i, Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                    "QUEUED", "admin", Instant.now(), null);
            db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at)"
                    + " VALUES (?,?,?,?,?,?,?,'ALERT',clock_timestamp()+interval '10 minutes')",
                    task.id(), task.symptom(), task.service(), java.sql.Timestamp.from(task.start()),
                    java.sql.Timestamp.from(task.end()), task.createdBy(), java.sql.Timestamp.from(task.createdAt()));
        }
        int workers = 8;
        var barrier = new CyclicBarrier(workers);
        var claimed = new ConcurrentLinkedQueue<RunIdentity>();
        try (var pool = Executors.newFixedThreadPool(workers)) {
            var futures = new ArrayList<Future<?>>();
            for (int w = 0; w < workers; w++) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    while (claimed.size() < total && System.nanoTime() < deadline) {
                        var batch = engine.claimBatch(3);
                        claimed.addAll(batch);
                        if (batch.isEmpty()) Thread.sleep(5);
                    }
                    return null;
                }));
            }
            for (var f : futures) f.get(30, TimeUnit.SECONDS);
        }
        assertThat(claimed).hasSize(total);
        assertThat(claimed.stream().map(RunIdentity::taskId).distinct().count()).isEqualTo(total);
        assertThat(claimed.stream().map(RunIdentity::runId).distinct().count()).isEqualTo(total);
        Integer running = db.queryForObject("SELECT count(*) FROM diagnosis_task WHERE status='RUNNING' AND attempts=1", Integer.class);
        assertThat(running).isEqualTo(total);
    }
}
