package io.rcagent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.agent.store.AgentEvidenceMapper;
import io.rcagent.agent.store.AgentLeaseMapper;
import io.rcagent.agent.store.AgentAttemptsMapper;
import io.rcagent.agent.store.AgentReportMapper;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.store.MyBatisAgentJournal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.agent.*;
import io.rcagent.alert.*;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.*;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.*;
import java.net.URI;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static io.rcagent.FaultMatrixReport.*;
import static org.assertj.core.api.Assertions.*;

class FaultMatrixIT {
    final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    final DiagnosticReport draft=new DiagnosticReport(DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,"synthetic",List.of(),List.of(),List.of(),List.of("missing"),List.of(),List.of());
    final DiagnosticTools.Result evidence=new DiagnosticTools.Result("CLICKHOUSE_LOGS","{}",true,Set.of("matrix"));
    @TempDir Path temp;
    JdbcTemplate db; TransactionTemplate tx; TaskService service; MyBatisExecutionStore worker; MyBatisAgentJournal journal;
    AgentEventMapper events; AgentEvidenceMapper evidenceMapper; AgentReportMapper reports; AlertMapper alerts; AlertIngestion intake; InvocationLedger ledger;
    final long seed=Long.getLong("rcagent.faultMatrix.seed",907L);
    final FaultMatrixReport report=new FaultMatrixReport(); List<Step> steps;
    static final String PG="pgvector/pgvector:0.8.0-pg17", CH="clickhouse/clickhouse-server:25.3.3.42", KAFKA="apache/kafka:4.0.0", REDIS="redis:7.4.2-alpine";
    @Test void runMatrix() throws Exception {
        String head=git("rev-parse","HEAD"); boolean dirty=!git("status","--porcelain","--untracked-files=normal").isEmpty();
        try(var pg=new PostgreSQLContainer<>(DockerImageName.parse(PG).asCompatibleSubstituteFor("postgres"));
            var ch=new GenericContainer<>(CH).withEnv("CLICKHOUSE_SKIP_USER_SETUP","1").withExposedPorts(8123).waitingFor(Wait.forHttp("/ping"));
            var broker=new KafkaContainer(KAFKA);var redis=new GenericContainer<>(REDIS).withExposedPorts(6379);var ds=new HikariDataSource()) {
            pg.start(); ch.start(); broker.start(); redis.start();
            for(String ddl:List.of("001_logs.sql","002_metrics.sql","003_spans.sql")) {
                ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse",ddl).toAbsolutePath()),"/tmp/matrix.sql");
                assertThat(ch.execInContainer("sh","-c","clickhouse-client --multiquery < /tmp/matrix.sql").getExitCode()).isZero();
            }
            ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword()); setup(ds);
            try(var transport=new MatrixClickHouse(ch);var kafka=new MatrixReplayBroker(broker.getBootstrapServers(),transport.http,json)) {
                var windows=new ArrayList<>(List.of(Window.values())); var order=new Random(seed);
                for(int i=0;i<10;i++) {
                    Collections.shuffle(windows,order);
                    for(Window w:windows) {
                        db.execute("TRUNCATE diagnosis_task,alert_record,alert_event,alert_group CASCADE"); steps=new ArrayList<>();
                        switch(w) {
                            case LOST_RESPONSE -> { var one=create("lost"); var two=create("lost"); assertThat(two.id()).isEqualTo(one.id()); assertThat(count("diagnosis_task")).isOne(); record("REPLAYED",one.id(),null,count("diagnosis_task")); }
                            case ALERT_PUBLISH -> alertPublish();
                            case CHECKPOINT_RECLAIM,STALE_WORKER,HIDDEN_DRAFT,LATE_USAGE,CANCEL_COMPLETE -> leaseWindow(w,i);
                            case LOST_WAKE -> cursor(redis);
                            case OFFSET_REPLAY -> record("FINAL_UNIQUE",null,null,kafka.replay(i));
                            default -> throw new AssertionError(w);
                        }
                        report.trials.add(new Trial(w,i,List.copyOf(steps)));
                    }
                }
            }
        }
        var out=report.finish(Path.of(System.getProperty("rcagent.faultMatrix.out","target/fault-matrix-evidence")),head,dirty,seed,Map.of("pg",PG,"clickhouse",CH,"kafka",KAFKA,"redis",REDIS));
        System.out.println("Fault matrix evidence: "+out.toAbsolutePath());
    }
    static class MatrixClickHouse implements AutoCloseable {
        final ClickHouseV2 http;
        MatrixClickHouse(GenericContainer<?> c) { http=new ClickHouseV2(new TelemetryProperties(URI.create("http://"+c.getHost()+":"+c.getMappedPort(8123)),"default",""),new StorageAdmission()); }
        public void close(){http.close();}
    }
    String git(String... args) throws Exception {var cmd=new ArrayList<>(List.of("git"));cmd.addAll(List.of(args));var p=new ProcessBuilder(cmd).start();String text=new String(p.getInputStream().readAllBytes());assertThat(p.waitFor()).isZero();return text.trim();}
    void setup(HikariDataSource ds) throws Exception {
        Flyway.configure().dataSource(ds).load().migrate();db=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        var cfg=new org.apache.ibatis.session.Configuration();cfg.setMapUnderscoreToCamelCase(true);cfg.addMapper(InvocationLedger.class);
        var f=new SqlSessionFactoryBean();f.setDataSource(ds);f.setConfiguration(cfg);f.setTypeHandlers(new UuidTypeHandler());f.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"),new ClassPathResource("mappers/AgentEventMapper.xml"),new ClassPathResource("mappers/AgentEvidenceMapper.xml"),new ClassPathResource("mappers/AgentAttemptsMapper.xml"),new ClassPathResource("mappers/AgentReportMapper.xml"),new ClassPathResource("mappers/AgentLeaseMapper.xml"),new ClassPathResource("mappers/AlertMapper.xml"));
        var session=new SqlSessionTemplate(f.getObject());var tasks=session.getMapper(TaskMapper.class); events=session.getMapper(AgentEventMapper.class);evidenceMapper=session.getMapper(AgentEvidenceMapper.class);reports=session.getMapper(AgentReportMapper.class);var leases=session.getMapper(AgentLeaseMapper.class);ledger=session.getMapper(InvocationLedger.class);alerts=session.getMapper(AlertMapper.class);
        var config=SchedulingProperties.defaults();var store=new MyBatisTaskStore(tasks,config);worker=new MyBatisExecutionStore(tasks,config,io.rcagent.outbox.OutboundEventRecorder.noop());service=new TaskService(store,worker,new io.rcagent.alias.ServiceAliasService(org.mockito.Mockito.mock(io.rcagent.alias.AliasStore.class)), event -> {});
        journal=new MyBatisAgentJournal(events,evidenceMapper,reports,leases,tasks,config,json,event->{},new io.rcagent.alert.AlertContextQueries(alerts),ledger);intake=new AlertIngestion(new AlertNormalizer(json,"matrix"),new AlertPlanner(new AlertTaskPolicy(),Duration.ofMinutes(1),UUID::randomUUID),new MyBatisAlertStore(alerts,store),tx,Clock.systemUTC());
    }
    <T>T commit(Supplier<T> s){return tx.execute(t->s.get());}
    void record(String state,UUID task,UUID token,long value){steps.add(observed(state,task,token,value));}
    int count(String table){return db.queryForObject("SELECT count(*) FROM "+table,Integer.class);}
    TaskView create(String key){return commit(()->service.create(new TaskRequest("matrix","matrix",Instant.EPOCH,Instant.EPOCH.plusSeconds(60),key),"tester"));}
    RunIdentity claim(){var r=commit(()->worker.claimBatch(1).stream().findFirst().orElseThrow());record("CLAIMED",r.taskId(),r.runId(),1);return r;}
    void expire(RunIdentity r){assertThat(db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()-interval '1 second' WHERE id=? AND lease_token=?",r.taskId(),r.runId())).isOne();record("LEASE_EXPIRED",r.taskId(),r.runId(),1);}
    boolean finish(RunIdentity r){return commit(()->worker.finish(r.taskId(),r.runId(),"COMPLETED",null));}
    void draft(RunIdentity r){tx.executeWithoutResult(t->journal.report(r.taskId(),r.runId(),draft));}
    void lost(Runnable action){assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.code()).isEqualTo("LEASE_LOST"));}
    void leaseWindow(Window w,int iteration) throws Exception {
        var task=create("matrix").id();var old=claim();UUID run=old.runId();
        switch(w){
            case CHECKPOINT_RECLAIM -> {
                UUID original=commit(()->journal.evidence(task,run,evidence,UUID.randomUUID()));String digest=db.queryForObject("SELECT input_digest FROM diagnosis_task WHERE id=?",String.class,task);
                expire(old);commit(worker::recover);var next=claim();
                // A retry starts a fresh run. Old query results are never adopted.
                var fresh=evidenceMapper.evidenceList(task,next.runId());
                assertThat(fresh).isEmpty();
                assertThat(evidenceMapper.evidenceList(task,run)).extracting(AgentEvidenceMapper.Evidence::id).containsExactly(original);
                assertThat(db.queryForObject("SELECT input_digest FROM diagnosis_task WHERE id=?",String.class,task)).isEqualTo(digest);record("FRESH_RUN_NO_ADOPTION",task,next.runId(),0); }
            case STALE_WORKER -> {
                var parked=new CountDownLatch(1);var resume=new CountDownLatch(1);
                try(var pool=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1))) {
                    var stale=pool.submit(()->{parked.countDown();if(!resume.await(15,TimeUnit.SECONDS))throw new AssertionError("worker not resumed");
                        lost(()->commit(()->journal.evidence(task,run,evidence,null)));lost(()->draft(old));return finish(old);});
                    try {
                        assertThat(parked.await(5,TimeUnit.SECONDS)).isTrue();
                        db.update("UPDATE diagnosis_task SET lease_until=clock_timestamp()+interval '2 seconds' WHERE id=? AND lease_token=?",task,run);
                        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).until(()->Boolean.TRUE.equals(db.queryForObject("SELECT lease_until<=clock_timestamp() FROM diagnosis_task WHERE id=?",Boolean.class,task)));
                        record("LEASE_EXPIRED",task,run,1); commit(worker::recover);var next=claim();assertThat(next.runId()).isNotEqualTo(run);
                        resume.countDown();assertThat(stale.get(5,TimeUnit.SECONDS)).isFalse();
                        assertThat(db.queryForObject("SELECT (SELECT count(*) FROM agent_report WHERE task_id=?)+(SELECT count(*) FROM agent_evidence WHERE task_id=?)",Integer.class,task,task)).isZero();record("STALE_WRITES",task,run,0);
                        draft(next);assertThat(finish(next)).isTrue();assertThat(finish(next)).isFalse();assertThat(reports.finalReport(task).orElseThrow().runId()).isEqualTo(next.runId());record("PUBLISHED",task,next.runId(),1);
                    } finally { resume.countDown(); }
                } }
            case HIDDEN_DRAFT -> {draft(old);expire(old);commit(worker::recover);assertThat(db.queryForObject("SELECT count(*) FROM agent_report WHERE task_id=?",Integer.class,task)).isOne();assertThat(reports.finalReport(task)).isEmpty();assertThat(db.queryForObject("SELECT completed_run FROM diagnosis_task WHERE id=?",UUID.class,task)).isNull();record("HIDDEN_DRAFT",task,run,1);}
            case CANCEL_COMPLETE -> {draft(old);var results=race(()->{try{worker.cancel(task);return true;}catch(BusinessException e){assertThat(e.code()).isEqualTo("TASK_TERMINAL");return false;}},()->finish(old));
                assertThat(results).containsExactlyInAnyOrder(true,false);boolean published=results.getLast();assertThat(reports.finalReport(task).isPresent()).isEqualTo(published);String state=service.get(task).status();assertThat(state).isEqualTo(published?"COMPLETED":"CANCELLED");assertThat(finish(old)).isFalse();record(state,task,run,published?1:0); }
            case LATE_USAGE -> {UUID id=UUID.randomUUID();tx.executeWithoutResult(t->journal.modelStart(id,task,run,1,"CHAT"));expire(old);commit(worker::recover);
                var usage=iteration%2==0?new DiagnosticModel.Usage(2,3,5,"STOP"):null;String state=usage==null?"USAGE_UNKNOWN":"COMPLETED";
                lost(()->tx.executeWithoutResult(t->journal.modelFinish(id,state,usage,3)));
                var receipt=ledger.list(task,run).getFirst();assertThat(receipt.state()).as("late ledger write fenced").isEqualTo("STARTED");assertThat(receipt.totalTokens()).isNull();
                assertThat(ledger.finish(id,"FAILED",null,4,600,null)).as("duplicate terminal transition").isZero();
                lost(()->draft(old));assertThat(db.queryForObject("SELECT count(*) FROM agent_report WHERE task_id=?",Integer.class,task)).as("late business write").isZero();record("LEDGER_FENCED",task,run,0); }
            default -> throw new AssertionError(w);
        }
    }
    static <T>List<T> race(Callable<T> a,Callable<T> b)throws Exception {try(var pool=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2))){var gate=new CyclicBarrier(2);var left=pool.submit(()->{gate.await(5,TimeUnit.SECONDS);return a.call();});var right=pool.submit(()->{gate.await(5,TimeUnit.SECONDS);return b.call();});return List.of(left.get(15,TimeUnit.SECONDS),right.get(15,TimeUnit.SECONDS));}}
    AlertPlan.Receipt notice(String name){return intake.accept(new AlertWebhook("4","g","firing","matrix",Map.of(),0L,List.of(new AlertWebhook.Alert("firing",Map.of("alertname",name,"service_name","matrix"),Map.of(),Instant.now(),null,null))));}
    void alertPublish()throws Exception {var a=notice("A").items().getFirst();var old=claim();draft(old);var before=alerts.taskContext(a.taskId());var b=new java.util.concurrent.atomic.AtomicReference<AlertPlan.Item>();assertThat(race(()->{b.set(notice("B").items().getFirst());return true;},()->finish(old))).containsOnly(true);
        assertThat(b.get().taskId()).isNotEqualTo(a.taskId());assertThat(alerts.taskContext(a.taskId())).isEqualTo(before);assertThat(alerts.taskContext(b.get().taskId()).getFirst().eventId()).isEqualTo(b.get().eventId());assertThat(reports.finalReport(a.taskId()).orElseThrow().runId()).isEqualTo(old.runId());record("PUBLISHED",a.taskId(),old.runId(),1);record("NEW_ALERT",b.get().taskId(),null,1);}
    void cursor(GenericContainer<?> redis)throws Exception {var task=create("cursor").id();var r=claim();tx.executeWithoutResult(t->journal.event(task,r.runId(),"RUN_STARTED","synthetic"));var seen=new ArrayList<>(events.eventsById(task,0).stream().map(AgentEventMapper.Event::id).toList());
        db.update("INSERT INTO agent_event(task_id,run_id,type,summary) SELECT ?,?,'MODEL_ROUND','synthetic' FROM generate_series(1,105)",task,r.runId());var sent=redis.execInContainer("redis-cli","PUBLISH","rcagent:task-events",task.toString());assertThat(sent.getStdout().trim()).isEqualTo("0");
        for(;;){var page=events.eventsById(task,seen.getLast());if(page.isEmpty())break;page.forEach(e->seen.add(e.id()));}assertThat(seen).containsExactlyElementsOf(db.queryForList("SELECT id FROM agent_event WHERE task_id=? ORDER BY id",Long.class,task));record("CURSOR_CAUGHT_UP",task,r.runId(),seen.size());}
}
