package io.rcagent.alert;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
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
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class AlertInputCoverageIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    final Instant now=Instant.parse("2026-01-01T00:10:00Z");
    AlertWebhook.Alert alert(int i,String status,String summary) {
        return new AlertWebhook.Alert(status,Map.of("service_name","orders","alertname","alert-"+i),Map.of("summary",summary),now.minusSeconds(60),status.equals("resolved")?now:null,null);
    }
    AlertWebhook batch(List<AlertWebhook.Alert> alerts) { return new AlertWebhook("4","group",alerts.getFirst().status(),"rcagent",Map.of(),0L,alerts); }
    @Test void taskInputsRemainFrozenRegardlessOfLaterDeliveriesAndTaskStatus() throws Exception {
        try (var ds=new HikariDataSource()) {
            ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
            Flyway.configure().dataSource(ds).load().migrate();
            var factory=new SqlSessionFactoryBean(); factory.setDataSource(ds); factory.setTypeHandlers(new UuidTypeHandler());
            var config=new org.apache.ibatis.session.Configuration(); config.setMapUnderscoreToCamelCase(true); factory.setConfiguration(config);
            factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"),new ClassPathResource("mappers/AlertMapper.xml"));
            var session=new SqlSessionTemplate(factory.getObject()); var alerts=session.getMapper(AlertMapper.class);
            var store=new MyBatisAlertStore(alerts,new MyBatisTaskStore(session.getMapper(TaskMapper.class),SchedulingProperties.defaults()));
            var intake=new AlertIngestion(new AlertNormalizer(new ObjectMapper(),"primary"),new AlertPlanner(new AlertTaskPolicy(),Duration.ofMinutes(15),UUID::randomUUID),
                    store,new TransactionTemplate(new DataSourceTransactionManager(ds)),Clock.fixed(now,ZoneOffset.UTC));
            var db=new JdbcTemplate(ds);
            var nine=batch(IntStream.range(0,9).mapToObj(i -> alert(i,"firing","initial")).toList());
            var first=intake.accept(nine); assertThat(first.createdTasks()).isEqualTo(2);
            UUID one=first.items().getFirst().taskId(),two=first.items().getLast().taskId();
            assertThat(alerts.taskContext(one)).hasSize(8); assertThat(alerts.taskContext(two)).hasSize(1);
            assertThat(intake.accept(nine).items()).allMatch(i -> i.taskId()==null && i.action()==AlertTaskPolicy.Action.DUPLICATE);
            var change=intake.accept(batch(List.of(alert(0,"firing","changed")))).items().getFirst();
            assertThat(change.taskId()).isNull(); assertThat(change.action()).isEqualTo(AlertTaskPolicy.Action.ANNOTATIONS_ONLY);
            int index=10;
            for (String state:List.of("RUNNING","WAITING_APPROVAL","COMPLETED")) {
                db.update("UPDATE diagnosis_task SET status=? WHERE id=?",state,one);
                var next=intake.accept(batch(List.of(alert(index++,"firing","new")))); assertThat(next.createdTasks()).isOne();
                assertThat(alerts.taskContext(next.items().getFirst().taskId())).hasSize(1);
            }
            assertThat(intake.accept(batch(List.of(alert(0,"resolved","ended")))).items().getFirst().taskId()).isNull();
            assertThat(alerts.taskContext(one)).hasSize(8).allMatch(c -> c.statusAtIntake().equals("FIRING") && c.summary().equals("initial"));
            assertThat(db.queryForObject("SELECT count(*) FROM task_outbox",Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM task_alert_context",Integer.class)).isEqualTo(12);
            assertThat(db.queryForObject("SELECT count(*) FROM diagnosis_task WHERE input_digest=encode(sha256(convert_to(input_snapshot,'UTF8')),'hex')",Integer.class)).isEqualTo(5);
        }
    }
}
