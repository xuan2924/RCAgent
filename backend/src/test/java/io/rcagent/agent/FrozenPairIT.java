package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.model.DeepSeekDiagnosticModel;
import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.RestModelTransport;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.agent.tools.ToolAuthorization;
import io.rcagent.agent.tools.ReadOnlyGuardrail;
import io.rcagent.agent.tools.LogDiagnosticTools;
import io.rcagent.agent.tools.MultiSignalDiagnosticTools;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.traces.ClickHouseSpans;
import io.rcagent.telemetry.storage.ClickHouseV2;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.ingest.InMemoryIngestionWatermark;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.signals.ServiceTopology;
import io.rcagent.telemetry.storage.StorageAdmission;
import io.rcagent.telemetry.storage.TelemetryProperties;
import io.rcagent.telemetry.traces.TraceQueries;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import javax.tools.ToolProvider;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Paid, opt-in paired study. One fresh database; each pair owns a disjoint window. */
@EnabledIfEnvironmentVariable(named="RCA_FROZEN_PAIR",matches="dev|formal")
class FrozenPairIT {
    static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
    static final String IMAGE="clickhouse/clickhouse-server:25.3.3.42";
    static final Set<String> TOOLS=Set.of("query_logs","aggregate_log_patterns","query_metrics","search_traces","get_trace","query_topology","read_evidence","submit_report");
    static final AgentLimits LIMITS=new AgentLimits(6,10,60000,16000);
    static final AgentSettings SETTINGS=new AgentSettings("deepseek-flash",AgentSettings.defaults().prompt(),LIMITS);
    @Test void runPairs() throws Exception {
        boolean formal="formal".equals(System.getenv("RCA_FROZEN_PAIR"));
        var out=Path.of(System.getenv("RCA_PAIR_DIR"));var pairs=JSON.readTree(Files.readString(out.resolve("input.json")));
        assertThat(pairs.size()).isEqualTo(formal?36:6);
        var results=Files.createDirectory(out.resolve("receipts"));
        var key=System.getenv("DeepSeek");assertThat(key!=null&&!key.isBlank()).isTrue();
        if(formal) compileBaseline(out);
        String password=UUID.randomUUID().toString();
        try(var ch=new GenericContainer<>(IMAGE).withEnv("CLICKHOUSE_PASSWORD",password).withExposedPorts(8123).waitingFor(Wait.forHttp("/ping"));var vf=Validation.buildDefaultValidatorFactory()) {
            ch.start();Files.writeString(out.resolve("container-id.txt"),ch.getContainerId());
            for(String ddl:List.of("001_logs.sql","002_metrics.sql","003_spans.sql")) {
                ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse",ddl).toAbsolutePath()),"/tmp/t.sql");
                assertThat(ch.execInContainer("sh","-c","clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/t.sql").getExitCode()).isZero();
            }
            var http=new ClickHouseV2(new TelemetryProperties(URI.create("http://"+ch.getHost()+":"+ch.getMappedPort(8123)),"default",password),new StorageAdmission());
            try {
                for(String table:List.of("logs","metrics","spans")) {
                    int n=0; var insert=new ArrayList<String>(); var cols=new java.util.LinkedHashSet<String>();
                    for(var p:pairs) for(var row:p.path("world").path(table)){insert.add(JSON.writeValueAsString(row));row.fieldNames().forEachRemaining(cols::add);n++;}
                    if(n>0)http.insertRows(table,String.join(",",cols),insert);
                    assertThat(http.query("SELECT count() FROM "+table+" FINAL FORMAT TabSeparatedRaw",Map.of()).trim()).isEqualTo(Integer.toString(n));
                }
                var v=vf.getValidator();var l=new LogQueries(new ClickHouseLogs(http,JSON),v);var m=new MetricQueries(new ClickHouseMetrics(http,JSON),v);
                var ss=new ClickHouseSpans(http,JSON,v);var t=new TraceQueries(ss,v);var top=new ServiceTopology(t,ss);
                var pool=new ThreadPoolExecutor(3,3,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(36));
                try {
                    var futures=new ArrayList<Future<Void>>();
                    for(var pair:pairs) futures.add(pool.submit(()->{
                        // Frozen rows are inserted directly rather than through the consumer, so mark every signal as fully ingested.
                        var ready=new InMemoryIngestionWatermark();
                        for(var signal:IngestionWatermark.Signal.values()) ready.advance(signal,Instant.parse("2100-01-01T00:00:00Z"));
                        var lt=new LogDiagnosticTools(l,ready,JSON);var st=new MultiSignalDiagnosticTools(m,t,top,ready,JSON);
                        DiagnosticTools tools=(task,c,a)->Set.of("query_logs","aggregate_log_patterns").contains(c.name())?lt.execute(task,c,a):st.execute(task,c,a);
                        for(var arm:pair.path("arms")) runOne(arm.asText(),pair,tools,key,results);
                        return null;
                    }));
                    for(var f:futures) f.get();
                } finally {pool.shutdownNow();assertThat(pool.awaitTermination(45,TimeUnit.SECONDS)).isTrue();}
            } finally {http.close();}
        }
    }
    static void runOne(String arm,JsonNode pair,DiagnosticTools tools,String key,Path out)throws Exception {
        var task=pair.path("world").path("task");String id=pair.path("id").asText();int rep=pair.path("rep").asInt();
        var j=new Journal(task.path("service").asText(),task.path("symptom").asText(),Instant.parse(task.path("start").asText()),Instant.parse(task.path("end").asText()));
        var modelProperties=ModelProperties.of("https://api.deepseek.com",key);
        var model=new DeepSeekDiagnosticModel(modelProperties,SETTINGS,TOOLS,new ModelGateway(modelProperties,new RestModelTransport(modelProperties)),JSON);
        var gate=new ReadOnlyGuardrail(ToolPolicy.defaults());var ctx=new AnalysisContext(new RunEvidence(j.task.id(),j.run),new RunBudget(LIMITS),TOOLS);
        var prefix="io.rcagent.agent."+(arm.equals("baseline")?"StudyOld":"");
        var settings=Class.forName(prefix+"AgentSettings").getConstructor(String.class,String.class,AgentLimits.class).newInstance(SETTINGS.model(),SETTINGS.prompt(),LIMITS);
        String prompt=(String)settings.getClass().getMethod("systemPrompt",Set.class).invoke(settings,TOOLS);
        var runner=Class.forName(prefix+"DiagnosticRuntime").getConstructor(DiagnosticModel.class,DiagnosticTools.class,AgentJournal.class,ObjectMapper.class,AgentLimits.class,String.class,ToolAuthorization.class).newInstance(model,tools,j,JSON,LIMITS,prompt,gate);
        String error="";j.start=System.nanoTime();
        try {runner.getClass().getMethod("execute",UUID.class,UUID.class,AnalysisContext.class).invoke(runner,j.task.id(),j.run,ctx);}
        catch(InvocationTargetException e){if(e.getCause() instanceof BusinessException b)error=b.code();else throw e;}
        var row=new LinkedHashMap<String,Object>();row.put("elapsedMs",j.ms());row.put("arm",arm);row.put("id",id);row.put("rep",rep);row.put("runId",j.run);row.put("report",j.report);row.put("error",error);row.put("evidence",j.evidence);row.put("invocations",j.usage);row.put("toolAttempts",j.toolAttempts);row.put("transitions",j.transitions);
        Files.writeString(out.resolve(id+"-"+rep+"-"+arm+".json"),JSON.writeValueAsString(row),StandardOpenOption.CREATE_NEW);
        System.out.println("pair "+id+" "+rep+" "+arm+" "+error+" "+row.get("elapsedMs"));
        if(error.startsWith("MODEL_")) throw new IllegalStateException("Provider failure: "+error);
    }
    // Exact baseline sources; rename class symbols only to run the two versions side by side.
    static void compileBaseline(Path out)throws Exception {
        var args=new ArrayList<>(List.of("-proc:none","-encoding","UTF-8","-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),"-d",Path.of("target/test-classes").toAbsolutePath().toString()));
        for(String name:List.of("AgentSettings","DiagnosticRuntime")) {
            var p=new ProcessBuilder("git","show","4c046e1:backend/src/main/java/io/rcagent/agent/"+name+".java").start();
            String code=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertThat(p.waitFor()).isZero();
            var file=out.resolve("StudyOld"+name+".java");Files.writeString(file,code.replace(name,"StudyOld"+name));args.add(file.toString());
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new))).isZero();
    }
    private static final class Journal implements AgentJournal {
        final UUID run=UUID.randomUUID(); final TaskView task;
        final List<Map<String,Object>> evidence=new ArrayList<>(),usage=new ArrayList<>(),transitions=new ArrayList<>();
        int toolAttempts; DiagnosticReport report; long start;
        Journal(String service,String symptom,Instant begin,Instant end){task=new TaskView(UUID.randomUUID(),symptom,service,begin,end,"RUNNING","study",end,null);}
        long ms(){return (System.nanoTime()-start)/1_000_000;}
        public TaskView checkActive(UUID t,UUID r){assertThat(t).isEqualTo(task.id());assertThat(r).isEqualTo(run);return task;}
        public java.util.List<AgentJournal.AlertContext> alertContext(UUID t){return java.util.List.of();}
        public void modelStart(UUID id,UUID t,UUID r,int round,String mode){}
        public void event(UUID t,UUID r,String type,String summary,UUID invocation){event(t,r,type,summary);}
        public UUID evidence(UUID t,UUID r,DiagnosticTools.Result result,UUID invocation){var id=UUID.randomUUID();evidence.add(Map.of("id",id,"runId",r,"source",result.source(),"content",result.content(),"hasObservations",result.hasObservations(),"ms",ms()));return id;}
        public void event(UUID t,UUID r,String type,String summary){
            if(type.equals("TOOL_STARTED")) toolAttempts++;
            if(Set.of("TOOL_ERROR","REPORT_ONLY","REPORT_REPAIR_REQUESTED").contains(type)) transitions.add(Map.of("type",type,"summary",summary,"ms",ms()));
        }
        public void report(UUID t,UUID r,DiagnosticReport value){report=value;}
        public void modelFinish(UUID id,String state,DiagnosticModel.Usage u,long latency){var row=new LinkedHashMap<String,Object>();row.put("runId",run);row.put("state",state);row.put("latencyMs",latency);row.put("totalTokens",u==null?null:u.totalTokens());usage.add(row);}
    }
}
