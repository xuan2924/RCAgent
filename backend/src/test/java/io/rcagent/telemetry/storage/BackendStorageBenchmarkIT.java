package io.rcagent.telemetry.storage;

import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.metrics.ClickHouseMetrics;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricObservation;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.metrics.MetricSample;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import java.net.URI;
import java.nio.file.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;

/** Paid-model-free, opt-in paired storage benchmark. Never connects to an existing database. */
@EnabledIfEnvironmentVariable(named="RCA_STORAGE_BENCH",matches="yes")
class BackendStorageBenchmarkIT {
    static final String IMAGE="clickhouse/clickhouse-server:25.3.3.42";
    static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
    static final Instant START=Instant.now().minus(2,ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(12,ChronoUnit.HOURS);
    static final int ROUNDS=20;
    static final String SVC="mock-orders", GW="mock-gateway", TARGET="db.client.connection.pending_requests";
    static final String[] NAMES={TARGET,"mock.scenario.revision","http.server.request.count","log.error.count","mock.scenario.revision","http.server.request.count","log.error.count","db.client.connection.count","db.client.connection.max"};
    static String service(int k){return k>=4&&k<=6?GW:SVC;}
    static MetricKind kind(int k){return k==2||k==3||k==5||k==6?MetricKind.COUNTER:MetricKind.GAUGE;}
    static Path out(){return Path.of(Objects.requireNonNull(System.getenv("RCA_STORAGE_DIR")));}
    static void save(String name,Object value)throws Exception{Files.writeString(out().resolve(name),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value)+"\n",StandardOpenOption.CREATE_NEW);}
    final List<Map<String,Object>> wall=new ArrayList<>(),writes=new ArrayList<>();
    ClickHouseV2 http; Tagged tagged; ClickHouseMetrics metrics;
    class Tagged implements ClickHouseTransport {
        String name="setup",sql; Map<String,String> args;int calls;boolean allowFinalIndexes;
        public String query(String s,Map<String,String> p){calls++;args=p;
            String settings=" SETTINGS log_comment='bs:"+name+"'"+(allowFinalIndexes?",use_skip_indexes_if_final=1":"");
            sql=s.replace(" FORMAT JSONEachRow",settings+" FORMAT JSONEachRow");return http.query(sql,p);}
        public void insertRows(String t,String c,List<String> r){http.insertRows(t,c,r);}
    }
    <T>T measured(String arm,int round,Supplier<T> op){tagged.name=arm+"_"+round;int old=tagged.calls;long t=System.nanoTime();T v=op.get();long ns=System.nanoTime()-t;
        if(round>=0)wall.add(Map.of("arm",arm,"round",round,"elapsedUs",ns/1000,"httpCalls",tagged.calls-old));return v;}
    String scalar(String sql){return http.query(sql.contains(" FORMAT ")?sql:sql+" FORMAT TabSeparatedRaw",Map.of()).trim();}
    @Test void realStorage() throws Exception {
        Files.createDirectories(out());String pw=UUID.randomUUID().toString();
        try(var ch=new GenericContainer<>(IMAGE).withEnv("CLICKHOUSE_PASSWORD",pw).withExposedPorts(8123)
                .withCreateContainerCmdModifier(c->c.getHostConfig().withMemory(3L<<30).withNanoCPUs(2_000_000_000L))
                .waitingFor(Wait.forHttp("/ping"))) {
            ch.start();save("containers.json",Map.of("ch",ch.getContainerId(),"chImage",IMAGE));
            for(String ddl:List.of("001_logs.sql","002_metrics.sql","004_v1_indexes_and_rollups.sql")){
                ch.copyFileToContainer(MountableFile.forHostPath(Path.of("../deploy/clickhouse",ddl).toAbsolutePath()),"/tmp/ddl.sql");
                var r=ch.execInContainer("sh","-c","clickhouse-client --password \"$CLICKHOUSE_PASSWORD\" --multiquery < /tmp/ddl.sql");assertThat(r.getExitCode()).as(ddl).isZero();}
            http=new ClickHouseV2(new TelemetryProperties(URI.create("http://"+ch.getHost()+":"+ch.getMappedPort(8123)),"default",pw),new StorageAdmission());
            try {
                tagged=new Tagged();metrics=new ClickHouseMetrics(tagged,JSON);
                http.execute("INSERT INTO metrics_1m_epoch VALUES ("+(START.toEpochMilli()-60000)+")");
                http.execute("CREATE TABLE logs_control AS logs");
                http.execute("ALTER TABLE logs_control DROP INDEX severity_idx, DROP INDEX message_idx");
                // Keep the deliberately replayed raw versions on disk, and both log layouts identical.
                for(String name:List.of("metrics","logs","logs_control"))http.execute("SYSTEM STOP MERGES rcagent."+name);
                seedMetrics(); metricReads(); batchReads(); logReads();
                http.execute("SYSTEM FLUSH LOGS");
                String q=scalar("SELECT substring(log_comment,4) AS tag,query_id,read_rows,read_bytes,query_duration_ms,ProfileEvents['SelectedMarks'] AS selected_marks,tables FROM system.query_log WHERE type='QueryFinish' AND is_initial_query=1 AND startsWith(log_comment,'bs:') ORDER BY event_time_microseconds FORMAT JSONEachRow");
                var counts=new HashMap<String,Integer>();for(String line:q.lines().toList()) counts.merge(JSON.readTree(line).get("tag").asText(),1,Integer::sum);
                for(var measurement:wall)assertThat(counts.get(measurement.get("arm")+"_"+measurement.get("round"))).as("query_log %s",measurement).isEqualTo(measurement.get("httpCalls"));
                Files.writeString(out().resolve("query-log.jsonl"),q+"\n",StandardOpenOption.CREATE_NEW);
                save("wall.json",wall);save("writes.json",writes);
                save("environment.json",Map.of("windowStart",START.toString(),"chVersion",scalar("SELECT version()"),"physicalMetrics",scalar("SELECT count() FROM metrics"),"uniqueMetrics",scalar("SELECT count() FROM metrics FINAL"),"settings",scalar("SELECT name,value FROM system.settings WHERE name IN ('max_threads','use_skip_indexes_if_final','use_skip_indexes','optimize_move_to_prewhere_if_final','use_query_condition_cache') ORDER BY name")));
            }finally{http.close();}
        }
    }
    void seedMetrics(){
        // Per minute: 1,000 unique target samples (300 high), 400 companion samples, replay each high twice.
        var rows=new ArrayList<MetricSample>();var replay=new ArrayList<MetricSample>();long id=0;
        for(int minute=0;minute<60;minute++){
            for(int k=0;k<9;k++)for(int n=0;n<(k==0?1000:50);n++){
                var t=START.plusSeconds(60L*minute).plusMillis(20+n*(k==0?59:1100));
                double val=k==0?(n<300?100:10):1000.0*minute+n;
                var s=new MetricSample(new UUID(11,++id),t,service(k),service(k)+":epoch",NAMES[k],kind(k),"1",Map.of(),val);
                rows.add(s);if(k==0&&n<300)replay.add(s);
            }
            if(minute%5==4){metrics.append(rows);metrics.append(replay);metrics.append(replay);rows.clear();replay.clear();}
        }
        assertThat(rows).isEmpty();assertThat(scalar("SELECT count() FROM metrics")).isEqualTo("120000");assertThat(scalar("SELECT count() FROM metrics FINAL")).isEqualTo("84000");
    }
    MetricQuery query(int k,Instant start,Instant end,MetricAggregation agg){return new MetricQuery(service(k),NAMES[k],kind(k),service(k)+":epoch",start,end,agg,agg==MetricAggregation.RAW?1:60,2000);}
    void metricReads() throws Exception {
        Instant end=START.plusSeconds(3600);
        for(var agg:List.of(MetricAggregation.MIN,MetricAggregation.MAX,MetricAggregation.LAST)){
            var aligned=query(0,START,end,agg);var raw=query(0,START.plusMillis(1),end,agg); // first actual sample is at +20ms
            for(int r=-2;r<ROUNDS;r++){
                List<MetricObservation> a,b;
                if(r%2==0){a=measured(agg+"_raw",r,()->metrics.query(raw));b=measured(agg+"_mv",r,()->metrics.query(aligned));}
                else {b=measured(agg+"_mv",r,()->metrics.query(aligned));a=measured(agg+"_raw",r,()->metrics.query(raw));}
                assertThat(a).hasSize(60).containsExactlyElementsOf(b);assertThat(a).allMatch(v->v.sampleCount()==1000 && v.value()==(agg==MetricAggregation.MAX?100:10));
            }
        }
        tagged.name="avg_validation";var avg=metrics.query(query(0,START,end,MetricAggregation.AVG));assertThat(tagged.sql).contains("metrics FINAL").doesNotContain("avgMerge");
        assertThat(avg).hasSize(60).allMatch(v->v.value()==37.0 && v.sampleCount()==1000);
        var mv=Arrays.stream(scalar("SELECT avgMerge(average) FROM metrics_1m WHERE name='"+TARGET+"' GROUP BY minuteMillis ORDER BY minuteMillis").split("\\s+")).map(Double::valueOf).toList();
        assertThat(mv).hasSize(60).allMatch(x->x==60.625);save("avg-replay.json",Map.of("expected",37,"physicalRows",120000,"replayRows",36000,"targetUniquePerMinute",1000,"mvByMinute",mv,"rawFinalByMinute",avg.stream().map(MetricObservation::value).toList()));
    }
    void batchReads(){
        var qs=new ArrayList<MetricQuery>();for(int k=0;k<9;k++)qs.add(query(k,START,START.plusSeconds(60),MetricAggregation.RAW));
        for(int r=-2;r<ROUNDS;r++){
            List<List<MetricObservation>> a,b;Supplier<List<List<MetricObservation>>> serial=()->qs.stream().map(metrics::query).toList();
            if(r%2==0){a=measured("serial",r,serial);b=measured("union",r,()->metrics.queryBatch(qs));}
            else{b=measured("union",r,()->metrics.queryBatch(qs));a=measured("serial",r,serial);}
            assertThat(a).containsExactlyElementsOf(b);assertThat(a.stream().mapToInt(List::size).sum()).isEqualTo(1400);assertThat(a).allMatch(x->!x.isEmpty());
        }
    }
    void logReads() throws Exception {
        var index=new ClickHouseLogs(tagged,JSON);
        var control=new ClickHouseLogs(new ClickHouseTransport(){public String query(String sql,Map<String,String> p){return tagged.query(sql.replace("FROM logs FINAL","FROM logs_control FINAL"),p);}public void insertRows(String t,String c,List<String> r){http.insertRows("logs".equals(t)?"logs_control":t,c,r);}},JSON);
        for(int batch=0;batch<10;batch++){
            var rows=new ArrayList<LogEntry>();var replay=new ArrayList<LogEntry>();for(int i=batch*10000;i<(batch+1)*10000;i++){
                boolean bad=i>=92000&&i<93000;var entry=new LogEntry(new UUID(12,i+1),START.plusMillis(36L*i),SVC,"instance-1",bad?"ERROR":"INFO",JSON.writeValueAsString(Map.of("body",bad?"pool reservation deadline exceeded":"request completed normally","sequence",i)),null,null);
                rows.add(entry);if(i%5==0)replay.add(entry);
            }
            for(var store:batch%2==0?List.of(index,control):List.of(control,index)){
                for(var packet:List.of(rows,replay)) {
                    long start=System.nanoTime();store.append(packet);long elapsed=System.nanoTime()-start;
                    writes.add(Map.of("table",store==index?"logs":"logs_control","batch",batch,"rows",packet.size(),"elapsedUs",elapsed/1000));
                }
            }
        }
        var layouts=new LinkedHashMap<String,Object>();
        for(String table:List.of("logs","logs_control")){
            String physical=scalar("SELECT count() FROM "+table);
            String finalCounts=scalar("SELECT count(),uniqExact(eventId),countIf(severity='ERROR') FROM "+table+" FINAL");
            assertThat(physical).isEqualTo("120000");assertThat(finalCounts).isEqualTo("100000\t100000\t1000");
            layouts.put(table+"Counts",Map.of("physical",Integer.parseInt(physical),"finalUniqueErrors",finalCounts));
            layouts.put(table,scalar("SELECT count(),sum(rows),sum(marks) FROM system.parts WHERE active AND database='rcagent' AND table='"+table+"'"));
        }
        var q=new LogQuery(SVC,null,START,START.plusSeconds(3600),"reservation deadline",null,200,0,"ERROR");
        for(boolean allow:List.of(false,true)) {
        tagged.allowFinalIndexes=allow;String prefix=allow?"indexProfile_":"";
        for(int r=-2;r<ROUNDS;r++){
            List<LogEntry> a,b;
            if(r%2==0){a=measured(prefix+"logs_control",r,()->control.query(q));b=measured(prefix+"logs_index",r,()->index.query(q));}
            else{b=measured(prefix+"logs_index",r,()->index.query(q));a=measured(prefix+"logs_control",r,()->control.query(q));}
            assertThat(a).hasSize(201).containsExactlyElementsOf(b);assertThat(a).allMatch(v->v.message().contains("reservation deadline"));
        }
        for(var store:List.of(index,control)){
            tagged.name="explain";store.query(q);layouts.put(prefix+(store==index?"indexPlan":"controlPlan"),http.query("EXPLAIN indexes=1 "+tagged.sql.replace(" FORMAT JSONEachRow","")+" FORMAT TabSeparatedRaw",tagged.args));
        }
        }
        tagged.allowFinalIndexes=false;save("log-layout.json",layouts);
    }
}
