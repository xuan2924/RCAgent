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
        @Bean MyBatisExecutionStore engine(SqlSessionTemplate session) { return new MyBatisExecutionStore(session.getMapper(TaskMapper.class),settings,io.rcagent.outbox.OutboundEventRecorder.noop()); }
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
        engine=ctx.getBean(MyBatisExecutionStore.class); tasks=new TaskService(ctx.getBean(MyBatisTaskStore.class),engine,new io.rcagent.alias.ServiceAliasService(org.mockito.Mockito.mock(io.rcagent.alias.AliasStore.class)), event -> {});
    }
    @AfterEach void close() { ctx.close(); }
    TaskView manual(String key) { return tasks.create(new TaskRequest("symptom","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(60),key),"admin"); }
    int count(String sql) { return db.queryForObject(sql,Integer.class); }
    @Test void absoluteDeadlineAndStaleTokenFenceRequeues() {
        UUID expired=manual("expired").id();
        db.update("UPDATE diagnosis_task SET queue_deadline_at=clock_timestamp()-interval '1 second' WHERE id=?",expired);
        assertThat(engine.claimBatch(1).stream().findFirst()).isEmpty();
        assertThat(count("SELECT count(*) FROM diagnosis_task WHERE attempts=0 AND failure='QUEUE_TIMEOUT' AND status='FAILED'")).isOne();
        UUID id=manual("retry").id(); var deadline=db.queryForObject("SELECT queue_deadline_at FROM diagnosis_task WHERE id=?",java.sql.Timestamp.class,id);
        var old=engine.claimBatch(1).stream().findFirst().orElseThrow();
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp() WHERE id=?",id); engine.recover();
        var fresh=engine.claimBatch(1).stream().findFirst().orElseThrow(); assertThat(fresh.runId()).isNotEqualTo(old.runId());
        assertThat(engine.heartbeat(id,old.runId())).isFalse(); assertThat(engine.finish(id,old.runId(),"COMPLETED",null)).isFalse();
        assertThat(db.queryForObject("SELECT queue_deadline_at FROM diagnosis_task WHERE id=?",java.sql.Timestamp.class,id)).isEqualTo(deadline);
        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp(),queue_deadline_at=clock_timestamp() WHERE id=?",id); engine.recover();
        // A started run is requeued first; only the subsequent QUEUED wait can hit the queue deadline.
        assertThat(tasks.get(id).status()).isEqualTo("QUEUED"); assertThat(tasks.get(id).failure()).isEqualTo("LEASE_INTERRUPTED");
        assertThat(engine.claimBatch(1).stream().findFirst()).isEmpty();
        assertThat(tasks.get(id).failure()).isEqualTo("QUEUE_TIMEOUT");
    }
    @Test void listFiltersByServiceStatusAndSourceType() {
        var manual = manual("filter-manual");
        UUID alert = UUID.randomUUID();
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at) VALUES (?,'symptom','gateway',now()-interval '1 minute',now(),'system:alertmanager:test',now(),'ALERT',now()+interval '10 minutes')", alert);

        assertThat(tasks.list(new TaskQuery(null, 20, "gateway", "QUEUED", "ALERT")))
                .extracting(TaskView::id).containsExactly(alert);
        assertThat(tasks.list(new TaskQuery(null, 20, null, null, "MANUAL")))
                .extracting(TaskView::id).containsExactly(manual.id());
        assertThat(tasks.list(new TaskQuery(null, 20, "orders", null, null)))
                .extracting(TaskView::id).containsExactly(manual.id());
    }

    @Test void higherPriorityAlertTaskIsClaimedBeforeAnOlderNormalOne() {
        UUID normal=UUID.randomUUID(), urgent=UUID.randomUUID();
        String insert="INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at,priority) VALUES (?,'symptom',?,now()-interval '1 minute',now(),'system:alertmanager:test',now()-make_interval(mins => ?),'ALERT',now()+interval '10 minutes',?)";
        db.update(insert,normal,"orders",5,3);
        db.update(insert,urgent,"gateway",1,2);
        assertThat(engine.claimBatch(1)).singleElement().satisfies(run -> assertThat(run.taskId()).isEqualTo(urgent));
        assertThat(engine.claimBatch(1)).singleElement().satisfies(run -> assertThat(run.taskId()).isEqualTo(normal));
    }
    @Test void manualReserveKeepsReplayAvailableAndAlertOverflowStillArchives() {
        var first=manual("0"); for(int i=1;i<8;i++) manual(Integer.toString(i));
        assertThatThrownBy(() -> manual("overflow")).isInstanceOfSatisfying(BusinessException.class,e -> {assertThat(e.status().value()).isEqualTo(429); assertThat(e.code()).isEqualTo("MANUAL_QUEUE_FULL");});
        assertThat(manual("0").id()).isEqualTo(first.id());
        db.update("INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,created_by,created_at,source_type,queue_deadline_at) SELECT gen_random_uuid(),'symptom','orders',now()-interval '1 minute',now(),'system:alertmanager:test',now(),'ALERT',now()+interval '10 minutes' FROM generate_series(1,56)");
        var mapper=ctx.getBean(SqlSessionTemplate.class).getMapper(AlertMapper.class);
        var intake=new AlertIngestion(new AlertNormalizer(new ObjectMapper(),"primary"),new AlertPlanner(new AlertTaskPolicy(),Duration.ofMinutes(5),UUID::randomUUID),new MyBatisAlertStore(mapper,ctx.getBean(MyBatisTaskStore.class)),new TransactionTemplate(ctx.getBean(DataSourceTransactionManager.class)),Clock.systemUTC());
        var webhook=new AlertWebhook("4","g","firing","test",Map.of(),0L,List.of(new AlertWebhook.Alert("firing",Map.of("service_name","orders"),Map.of(),Instant.now(),null,null)));
        var receipt=intake.accept(webhook);
        assertThat(receipt.createdTasks()).isZero();
        assertThat(receipt.items()).singleElement().satisfies(i -> { assertThat(i.action()).isEqualTo(AlertTaskPolicy.Action.QUEUE_FULL); assertThat(i.taskId()).isNull(); });
        for(String table:List.of("alert_record","alert_event","alert_group")) assertThat(count("SELECT count(*) FROM "+table)).isOne();
        assertThat(count("SELECT count(*) FROM task_alert_context")).isZero();
        assertThat(count("SELECT count(*) FROM alert_event WHERE task_outcome='QUEUE_FULL'")).isOne();
        assertThat(count("SELECT count(*) FROM alert_record WHERE task_id IS NOT NULL")).isZero();
        assertThat(count("SELECT count(*) FROM diagnosis_task")).isEqualTo(64);
    }
}
