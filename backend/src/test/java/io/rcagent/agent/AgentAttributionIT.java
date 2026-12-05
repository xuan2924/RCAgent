package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.agent.store.AgentEvidenceMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.store.MyBatisAgentJournal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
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
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class AgentAttributionIT {
    @Container static final PostgreSQLContainer<?> pg=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));
    @Test void lateUsageHasNoBusinessAuthorityAndFreshRunDoesNotAdoptEvidence() throws Exception {
        try(var ds=new HikariDataSource()) {
            ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword()); Flyway.configure().dataSource(ds).load().migrate();
            var config=new org.apache.ibatis.session.Configuration(); config.addMapper(InvocationLedger.class); config.setMapUnderscoreToCamelCase(true);
            var factory=new SqlSessionFactoryBean(); factory.setConfiguration(config); factory.setDataSource(ds); factory.setTypeHandlers(new UuidTypeHandler());
            factory.setMapperLocations(new ClassPathResource("mappers/AgentEventMapper.xml"),new ClassPathResource("mappers/AgentEvidenceMapper.xml"),new ClassPathResource("mappers/AgentReportMapper.xml"),new ClassPathResource("mappers/AgentLeaseMapper.xml"),new ClassPathResource("mappers/TaskMapper.xml"));
            var session=new SqlSessionTemplate(factory.getObject()); var ledger=session.getMapper(InvocationLedger.class);
            var journal=new MyBatisAgentJournal(session.getMapper(AgentEventMapper.class),session.getMapper(AgentEvidenceMapper.class),session.getMapper(AgentReportMapper.class),session.getMapper(AgentLeaseMapper.class),session.getMapper(TaskMapper.class),SchedulingProperties.defaults(),new ObjectMapper(),event->{},null,ledger);
            var tx=new TransactionTemplate(new DataSourceTransactionManager(ds)); var db=new JdbcTemplate(ds);
            UUID task=UUID.randomUUID(),run=UUID.randomUUID(),fresh=UUID.randomUUID(),model=UUID.randomUUID(),tool=UUID.randomUUID();
            db.update("INSERT INTO diagnosis_task(id,service,symptom,window_start,window_end,status,created_by,created_at,started_at,lease_until,lease_token,input_digest) VALUES (?,'svc','err',now()-interval '1 minute',now(),'RUNNING','admin',now(),now(),now()+interval '1 minute',?,'abc')",task,run);
            assertThat(ledger.manifest(task,run,"{\"model\":\"test\"}",600)).isOne();
            assertThat(db.queryForObject("SELECT input_digest FROM agent_run_manifest WHERE run_id=?",String.class,run)).isEqualTo("abc");
            var result=new DiagnosticTools.Result("CLICKHOUSE_LOGS","{}",true,Set.of("svc"));
            tx.executeWithoutResult(t->{journal.modelStart(model,task,run,1,"CHAT");journal.event(task,run,"TOOL_STARTED","query_logs",tool);journal.evidence(task,run,result,tool);});
            journal.modelFinish(model,"COMPLETED",new DiagnosticModel.Usage(3,2,5,"STOP"),22,"test-model");
            assertThat(ledger.finish(model,"FAILED",null,25,600,"test-model")).isZero(); assertThat(ledger.list(task,run).getFirst().totalTokens()).isEqualTo(5);
            db.update("UPDATE diagnosis_task SET lease_token=? WHERE id=?",fresh,task);
            assertThatThrownBy(()->tx.executeWithoutResult(t->journal.evidence(task,run,result,null))).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.code()).isEqualTo("LEASE_LOST"));
            assertThatThrownBy(()->tx.executeWithoutResult(t->journal.report(task,run,null))).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.code()).isEqualTo("LEASE_LOST"));
            assertThat(db.queryForObject("SELECT count(*) FROM agent_report",Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT count(*) FROM agent_evidence WHERE run_id=?",Integer.class,run)).isOne();
            assertThat(db.queryForObject("SELECT count(*) FROM agent_event WHERE invocation_id=?",Integer.class,tool)).isEqualTo(2);
            // A retry belongs to the new lease token and sees no old evidence under its own run.
            assertThat(session.getMapper(AgentEvidenceMapper.class).evidenceList(task,fresh)).isEmpty();
        }
    }
}
