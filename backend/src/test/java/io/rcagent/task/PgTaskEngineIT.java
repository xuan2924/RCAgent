package io.rcagent.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.alert.*;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.*;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class PgTaskEngineIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    static final SchedulingProperties settings=SchedulingProperties.defaults();
    @EnableTransactionManagement(proxyTargetClass=true)
    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds=new HikariDataSource(); ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword()); return ds;
        }
        @Bean DataSourceTransactionManager transactions(HikariDataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean SqlSessionTemplate session(HikariDataSource ds) throws Exception {
            var factory=new SqlSessionFactoryBean(); factory.setDataSource(ds); factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"),new ClassPathResource("mappers/AlertMapper.xml"));
            return new SqlSessionTemplate(factory.getObject());
        }
        @Bean MyBatisTaskStore tasks(SqlSessionTemplate session) { return new MyBatisTaskStore(session.getMapper(TaskMapper.class),settings); }
        @Bean MyBatisExecutionStore engine(SqlSessionTemplate session) { return new MyBatisExecutionStore(session.getMapper(TaskMapper.class),settings); }
    }
    AnnotationConfigApplicationContext ctx;
    JdbcTemplate db;
    TaskService tasks;
    MyBatisExecutionStore engine;
    @BeforeEach void setup() {
        ctx=new AnnotationConfigApplicationContext(Config.class);
        var ds=ctx.getBean(HikariDataSource.class);
        Flyway.configure().dataSource(ds).load().migrate(); db=new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task,alert_record,alert_event,alert_group CASCADE");
        engine=ctx.getBean(MyBatisExecutionStore.class); tasks=new TaskService(ctx.getBean(MyBatisTaskStore.class),engine,new io.rcagent.alias.ServiceAliasService(org.mockito.Mockito.mock(io.rcagent.alias.AliasStore.class)));
    }
    @AfterEach void close() { ctx.close(); }
    TaskView manual(String key) { return tasks.create(new TaskRequest("symptom","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(60),key),"admin"); }
    int count(String sql) { return db.queryForObject(sql,Integer.class); }
    @Test void competingWorkersRunOnlyTwoAndEachTaskPublishesOnceWithoutNotifications() throws Exception {
        for(int i=0;i<4;i++) manual("key"+i);
        var started=new CountDownLatch(2); var release=new CountDownLatch(1);
        var runs=new ConcurrentHashMap<UUID,AtomicInteger>();
        DiagnosticExecutor executor=(id,run) -> { runs.computeIfAbsent(id,k -> new AtomicInteger()).incrementAndGet(); started.countDown();
            try { if(!release.await(15,TimeUnit.SECONDS)) throw new IllegalStateException("test release timed out"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); } };
        var p1=new DiagnosisPool(Duration.ofSeconds(5)); var p2=new DiagnosisPool(Duration.ofSeconds(5));
        var one=new PgTaskWorker(settings,engine,new TaskExecution(engine,executor),p1);
        var two=new PgTaskWorker(settings,engine,new TaskExecution(engine,executor),p2);
        try (var pollers=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2))) {
            var barrier=new CyclicBarrier(2);
            var first=pollers.submit(() -> { barrier.await(); one.poll(); return null; });
            var second=pollers.submit(() -> { barrier.await(); two.poll(); return null; });
            first.get(15,TimeUnit.SECONDS); second.get(15,TimeUnit.SECONDS);
            assertThat(started.await(10,TimeUnit.SECONDS)).isTrue(); one.poll(); two.poll();
            assertThat(count("SELECT count(*) FROM diagnosis_task WHERE lease_until>clock_timestamp() AND status='RUNNING'")).isEqualTo(2);
            release.countDown();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).until(() -> { one.poll(); two.poll(); return count("SELECT count(*) FROM diagnosis_task WHERE completed_run IS NOT NULL")==4; });
            assertThat(runs).hasSize(4); assertThat(runs.values()).allMatch(n -> n.get()==1);
        } finally { release.countDown(); p1.stop(); p2.stop(); }
    }
    @Test void absoluteDeadlineAndStaleTokenFenceRequeues() {
        UUID expired=manual("expired").id();
        db.update("UPDATE diagnosis_task SET queue_deadline_at=clock_timestamp()-interval '1 second' WHERE id=?",expired);
        assertThat(engine.claimNext()).isEmpty();
        assertThat(count("SELECT count(*) FROM diagnosis_task WHERE attempts=0 AND failure='QUEUE_TIMEOUT' AND status='FAILED'")).isOne();
        UUID id=manual("retry").id(); var deadline=db.queryForObject("SELECT queue_deadline_at FROM diagnosis_task WHERE id=?",java.sql.Timestamp.class,id);
        var old=engine.claimNext().orElseThrow();
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp() WHERE id=?",id); engine.recover();
        var fresh=engine.claimNext().orElseThrow(); assertThat(fresh.runId()).isNotEqualTo(old.runId());
        assertThat(engine.heartbeat(id,old.runId())).isFalse(); assertThat(engine.finish(id,old.runId(),"COMPLETED",null)).isFalse();
        assertThat(db.queryForObject("SELECT queue_deadline_at FROM diagnosis_task WHERE id=?",java.sql.Timestamp.class,id)).isEqualTo(deadline);
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp(),queue_deadline_at=clock_timestamp() WHERE id=?",id); engine.recover();
        assertThat(tasks.get(id).failure()).isEqualTo("QUEUE_TIMEOUT"); assertThat(engine.claimNext()).isEmpty();
    }
    @Test void manualReserveKeepsReplayAvailableAndAlertOverflowLeavesNoArchive() {
        var first=manual("0"); for(int i=1;i<8;i++) manual(Integer.toString(i));
        assertThatThrownBy(() -> manual("overflow")).isInstanceOfSatisfying(BusinessException.class,e -> {assertThat(e.status().value()).isEqualTo(429); assertThat(e.code()).isEqualTo("MANUAL_QUEUE_FULL");});
        assertThat(manual("0").id()).isEqualTo(first.id());
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at) SELECT gen_random_uuid(),'symptom','orders',now()-interval '1 minute',now(),'system:alertmanager:test',now(),'ALERT',now()+interval '10 minutes' FROM generate_series(1,56)");
        var mapper=ctx.getBean(SqlSessionTemplate.class).getMapper(AlertMapper.class);
        var intake=new AlertIngestion(new AlertNormalizer(new ObjectMapper(),"primary"),new AlertPlanner(new AlertTaskPolicy(),Duration.ofMinutes(5),UUID::randomUUID),new MyBatisAlertStore(mapper,ctx.getBean(MyBatisTaskStore.class)),new TransactionTemplate(ctx.getBean(DataSourceTransactionManager.class)),Clock.systemUTC());
        var webhook=new AlertWebhook("4","g","firing","test",Map.of(),0L,List.of(new AlertWebhook.Alert("firing",Map.of("service_name","orders"),Map.of(),Instant.now(),null,null)));
        assertThatThrownBy(() -> intake.accept(webhook)).isInstanceOfSatisfying(BusinessException.class,e -> { assertThat(e.code()).isEqualTo("ALERT_QUEUE_FULL"); assertThat(e.status().value()).isEqualTo(503); });
        for(String table:List.of("alert_record","alert_event","alert_group","task_alert_context")) assertThat(count("SELECT count(*) FROM "+table)).isZero();
        assertThat(count("SELECT count(*) FROM diagnosis_task")).isEqualTo(64);
    }
}
