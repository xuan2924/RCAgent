package io.rcagent.telemetry.metrics;

import io.rcagent.telemetry.storage.ClickHouseTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Repository
public class ClickHouseMetrics implements MetricStore, MetricWriter {
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    public ClickHouseMetrics(ClickHouseTransport transport,ObjectMapper json) { this.transport=transport; this.json=json; }

    public void append(List<MetricSample> samples) {
        if (samples.isEmpty()) return;
        try {
            var rows=new ArrayList<String>(samples.size());
            for (var sample:samples) {
                var row=Map.of("eventId",sample.eventId(),"timestampMillis",sample.timestamp().toEpochMilli(),"service",sample.service(),
                        "instance",sample.instance(),"name",sample.name(),"kind",sample.kind(),"unit",sample.unit(),
                        "labels",new TreeMap<>(sample.labels()),"value",sample.value());
                rows.add(json.writeValueAsString(row));
            }
            transport.insertRows("metrics","eventId,timestampMillis,service,instance,name,kind,unit,labels,value",rows);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw invalidResponse(); }
    }

    public List<MetricObservation> query(MetricQuery query) {
        var selection=selection(query);
        return decode(transport.query(selection.sql(),selection.parameters()));
    }

    public List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
        if(queries.isEmpty() || queries.size()>10) throw new IllegalArgumentException("Invalid metric batch size");
        var parts=new ArrayList<String>();
        var parameters=new LinkedHashMap<String,String>();
        for(int i=0;i<queries.size();i++) {
            var selection=selection(queries.get(i));
            String sql=selection.sql().replace(" FORMAT JSONEachRow","");
            for(var entry:selection.parameters().entrySet()) {
                sql=sql.replace("{"+entry.getKey()+":","{q"+i+"_"+entry.getKey()+":");
                parameters.put("q"+i+"_"+entry.getKey(),entry.getValue());
            }
            parts.add("SELECT "+i+" AS selectionIndex,* FROM ("+sql+")");
        }
        String response=transport.query(String.join(" UNION ALL ",parts)+" FORMAT JSONEachRow",parameters);
        var results=new ArrayList<List<MetricObservation>>();
        for(int i=0;i<queries.size();i++) results.add(new ArrayList<>());
        try(var reader=json.readerFor(Row.class).<Row>readValues(response)) {
            for(var row:reader.readAll()) {
                if(row.selectionIndex()==null || row.selectionIndex()<0 || row.selectionIndex()>=queries.size()) throw invalidResponse();
                results.get(row.selectionIndex()).add(observation(row));
            }
        } catch(java.io.IOException e) { throw invalidResponse(); }
        return results.stream().map(List::copyOf).toList();
    }

    @Override public List<MetricQueries.CounterChange> counterChanges(MetricQuery query) {
        var rows=counterRows(query);
        return rows.stream().map(row -> {
            var identity=identity(row);
            if(row.samples()==null || row.samples()<2 || row.firstMillis()==null || row.lastMillis()==null || row.firstMillis()>=row.lastMillis())
                return new MetricQueries.CounterChange(identity,null,null,0,row.samples()==null?0:row.samples().intValue());
            double seconds=Duration.ofMillis(row.lastMillis()-row.firstMillis()).toMillis()/1000.0;
            return new MetricQueries.CounterChange(identity,row.increase(),row.increase()/seconds,row.resets()==null?0:row.resets().intValue(),row.samples().intValue());
        }).toList();
    }

    @Override public List<BucketIncrease> bucketIncreases(MetricQuery query) {
        var rows=counterRows(query);
        return rows.stream().map(row -> new BucketIncrease(identity(row),row.samples()!=null && row.samples()<2?null:row.increase(),
                row.samples()==null?0:row.samples().intValue(),Instant.ofEpochMilli(row.firstMillis()==null?0:row.firstMillis()),
                Instant.ofEpochMilli(row.lastMillis()==null?0:row.lastMillis()))).toList();
    }

    @Override public List<MetricQueries.GaugeMean> gaugeMeans(MetricQuery query) {
        var parameters=baseParameters(query);
        String where="service={service:String} AND name={name:String} AND kind={kind:String} "
                +"AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} AND ({instance:String}='' OR instance={instance:String}) "
                +predicate(query,parameters,false);
        String group=query.acrossInstances()?"service,name,kind,unit,labelsJson":"service,instance,name,kind,unit,labelsJson";
        String sql="SELECT service,"+(query.acrossInstances()?"'*' AS instance":"instance")+",name,kind,unit,toJSONString(labels) AS labelsJson,"
                +"avg(value) AS mean,count() AS samples FROM metrics FINAL WHERE "+where+"GROUP BY "+group+" "
                +"ORDER BY name,unit,labelsJson LIMIT {limit:UInt32} FORMAT JSONEachRow";
        parameters.put("limit",Integer.toString(query.limit()+1));
        String response=transport.query(sql,parameters);
        try(var reader=json.readerFor(GaugeRow.class).<GaugeRow>readValues(response)) {
            var rows=reader.readAll();
            if(rows.size()>query.limit()) throw truncated();
            return rows.stream().map(row -> new MetricQueries.GaugeMean(identity(row.service(),row.instance(),row.name(),row.kind(),row.unit(),row.labelsJson()),row.mean(),row.samples().intValue())).toList();
        } catch(java.io.IOException e) { throw invalidResponse(); }
    }

    /** One bounded row per series: reset-aware increase computed from the ordered value array inside ClickHouse. */
    private List<CounterRow> counterRows(MetricQuery query) {
        var parameters=baseParameters(query);
        String where="service={service:String} AND name={name:String} AND kind={kind:String} "
                +"AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} AND ({instance:String}='' OR instance={instance:String}) "
                +predicate(query,parameters,false);
        // groupArray order is not guaranteed; sort (timestamp, value) pairs before reset-aware differencing.
        String sql="SELECT service,instance,name,kind,unit,labelsJson,"
                +"arraySum(arrayMap((current,previous) -> if(current<previous,current,current-previous),arrayPopFront(points),arrayPopBack(points))) AS increase,"
                +"arraySum(arrayMap((current,previous) -> if(current<previous,1,0),arrayPopFront(points),arrayPopBack(points))) AS resets,"
                +"length(points) AS samples,minMillis AS firstMillis,maxMillis AS lastMillis FROM ("
                +"SELECT service,instance,name,kind,unit,labelsJson,"
                +"arrayMap(pair -> tupleElement(pair,2),arraySort(groupArray((ts,value)))) AS points,min(ts) AS minMillis,max(ts) AS maxMillis FROM ("
                +"SELECT service,instance,name,kind,unit,toJSONString(labels) AS labelsJson,timestampMillis AS ts,max(value) AS value FROM metrics FINAL "
                +"WHERE "+where+"GROUP BY service,instance,name,kind,unit,labelsJson,ts) "
                +"GROUP BY service,instance,name,kind,unit,labelsJson) "
                +"ORDER BY service,instance,name,unit,labelsJson LIMIT {limit:UInt32} FORMAT JSONEachRow";
        parameters.put("limit",Integer.toString(query.limit()+1));
        try(var reader=json.readerFor(CounterRow.class).<CounterRow>readValues(transport.query(sql,parameters))) {
            var rows=reader.readAll();
            if(rows.size()>query.limit()) throw truncated();
            return rows;
        } catch(java.io.IOException e) { throw invalidResponse(); }
    }

    private record Selection(String sql,Map<String,String> parameters) {}

    private Selection selection(MetricQuery query) {
        var parameters=baseParameters(query);
        boolean raw=query.aggregation()==MetricAggregation.RAW;
        String aggregate=switch (query.aggregation()) {
            case RAW -> "value";
            case AVG -> "avg(value)";
            case MIN -> "min(value)";
            case MAX -> "max(value)";
            case LAST -> "argMax(value,tuple(timestampMillis,eventId))";
            case SUM -> "sum(value)";
        };
        String time=raw?"timestampMillis":"intDiv(timestampMillis,{bucketMillis:Int64})*{bucketMillis:Int64}";
        parameters.put("bucketMillis",Long.toString(query.bucketSeconds()*1000L));
        String filter=predicate(query,parameters,false);
        String rollupFilter=predicate(query,parameters,true);
        String instanceFilter="({instance:String}='' OR instance={instance:String}) ";
        String selectInstance="service,"+(query.acrossInstances()?"'*' AS instance":"instance")+",name,kind,unit";
        String groupColumns=query.acrossInstances()?"service,name,kind,unit,labelsJson":"service,instance,name,kind,unit,labelsJson";
        String orderInstance=query.acrossInstances()?"":"instance ASC,";
        String sql;
        if (raw || !rollupEligible(query)) {
            sql="SELECT "+selectInstance+",toJSONString(labels) AS labelsJson,"+time+" AS observedMillis,"+aggregate+" AS sampleValue,"
                    +(raw?"toUInt64(1)":"count()")+" AS sampleCount FROM metrics FINAL "
                    +"WHERE service={service:String} AND name={name:String} AND kind={kind:String} "
                    +"AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} AND "+instanceFilter
                    +filter
                    +(raw?"":"GROUP BY "+groupColumns+",observedMillis ")
                    +"ORDER BY observedMillis ASC,"+orderInstance+"unit ASC,labelsJson ASC"+(raw?",eventId ASC":"")+" LIMIT {limit:UInt32} FORMAT JSONEachRow";
        } else {
            String merge=switch(query.aggregation()) {
                case MIN -> "minMerge(minimum)";
                case MAX -> "maxMerge(maximum)";
                case LAST -> "argMaxMerge(latest)";
                default -> throw new IllegalStateException("Non-idempotent rollup");
            };
            String identity="service={service:String} AND name={name:String} AND kind={kind:String} AND "+instanceFilter;
            sql="WITH (SELECT min(startMillis) FROM metrics_1m_epoch) AS cutoff "
                    +"SELECT "+selectInstance+",labelsJson,intDiv(minuteMillis,{bucketMillis:Int64})*{bucketMillis:Int64} AS observedMillis,"
                    +merge+" AS sampleValue,uniqExactMerge(samples) AS sampleCount FROM ("
                    +"SELECT service,instance,name,kind,unit,labelsJson,minuteMillis,minimum,maximum,latest,samples FROM metrics_1m WHERE "
                    +identity+rollupFilter+" AND minuteMillis>=cutoff AND minuteMillis>={start:Int64} AND minuteMillis<{end:Int64} UNION ALL "
                    +"SELECT service,instance,name,kind,unit,toJSONString(labels) AS labelsJson,intDiv(timestampMillis,60000)*60000 AS minuteMillis,"
                    +"minState(value) AS minimum,maxState(value) AS maximum,argMaxState(value,tuple(timestampMillis,eventId)) AS latest,uniqExactState(eventId) AS samples "
                    +"FROM metrics FINAL WHERE "+identity+filter+"AND timestampMillis<cutoff AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} "
                    +"GROUP BY service,instance,name,kind,unit,labelsJson,minuteMillis) "
                    +"GROUP BY "+groupColumns+",observedMillis ORDER BY observedMillis ASC,"+orderInstance+"unit ASC,labelsJson ASC LIMIT {limit:UInt32} FORMAT JSONEachRow";
        }
        parameters.put("limit",Integer.toString(query.limit()+1));
        return new Selection(sql,Map.copyOf(parameters));
    }

    private static boolean rollupEligible(MetricQuery query) {
        boolean idempotent=Set.of(MetricAggregation.MIN,MetricAggregation.MAX,MetricAggregation.LAST).contains(query.aggregation());
        boolean kindSupported=query.kind()==MetricKind.GAUGE||query.kind()==MetricKind.COUNTER&&query.aggregation()==MetricAggregation.LAST;
        return idempotent && kindSupported && query.start().toEpochMilli()%60000==0 && query.end().toEpochMilli()%60000==0 && query.bucketSeconds()%60==0;
    }

    private static Map<String,String> baseParameters(MetricQuery query) {
        var parameters=new LinkedHashMap<String,String>();
        parameters.put("service",query.service());
        parameters.put("name",query.name());
        parameters.put("kind",query.kind().name());
        parameters.put("start",Long.toString(query.start().toEpochMilli()));
        parameters.put("end",Long.toString(query.end().toEpochMilli()));
        parameters.put("instance",Objects.requireNonNullElse(query.instance(),""));
        return parameters;
    }

    /** Multiple label filters plus the legacy single-key form, bound as parameters and never interpolated. */
    private static String predicate(MetricQuery query,Map<String,String> parameters,boolean rollup) {
        var conditions=new ArrayList<String>();
        int index=0;
        if (query.labelKey()!=null && !query.labelKey().isBlank()) {
            conditions.add(condition(parameters,index++,query.labelKey(),query.labelValue(),rollup));
        }
        for (var entry:query.labelFilters().entrySet()) {
            conditions.add(condition(parameters,index++,entry.getKey(),entry.getValue(),rollup));
        }
        return conditions.isEmpty()?"":"AND "+String.join(" AND ",conditions)+" ";
    }

    private static String condition(Map<String,String> parameters,int index,String key,String value,boolean rollup) {
        String keyParameter="labelKey"+index,valueParameter="labelValue"+index;
        parameters.put(keyParameter,key);
        parameters.put(valueParameter,value);
        return rollup
                ? "JSONHas(labelsJson,{"+keyParameter+":String}) AND JSONExtractString(labelsJson,{"+keyParameter+":String})={"+valueParameter+":String}"
                : "mapContains(labels,{"+keyParameter+":String}) AND labels[{"+keyParameter+":String}]={"+valueParameter+":String}";
    }

    private List<MetricObservation> decode(String response) {
        try (var reader=json.readerFor(Row.class).<Row>readValues(response)) {
            var result=new ArrayList<MetricObservation>();
            for (var row:reader.readAll()) result.add(observation(row));
            return List.copyOf(result);
        } catch (java.io.IOException e) { throw invalidResponse(); }
    }

    private MetricObservation observation(Row row) throws java.io.IOException {
        if (row.observedMillis()==null || row.sampleValue()==null || !Double.isFinite(row.sampleValue()) || row.sampleCount()==null || row.sampleCount()<1)
            throw invalidResponse();
        var identity=identity(row.service(),row.instance(),row.name(),row.kind(),row.unit(),row.labelsJson());
        return new MetricObservation(Instant.ofEpochMilli(row.observedMillis()),identity,row.sampleValue(),row.sampleCount());
    }

    private MetricIdentity identity(CounterRow row) { return identity(row.service(),row.instance(),row.name(),row.kind(),row.unit(),row.labelsJson()); }
    private MetricIdentity identity(String service,String instance,String name,MetricKind kind,String unit,String labelsJson) {
        if (service==null || instance==null || name==null || kind==null || unit==null || labelsJson==null) throw invalidResponse();
        try {
            Map<String,String> labels=json.readValue(labelsJson,new TypeReference<>() {});
            if (labels==null) throw invalidResponse();
            return new MetricIdentity(service,instance,name,kind,unit,labels);
        } catch (java.io.IOException e) { throw invalidResponse(); }
    }

    private record Row(String service,String instance,String name,MetricKind kind,String unit,String labelsJson,Long observedMillis,Double sampleValue,Long sampleCount,Integer selectionIndex) {}
    private record CounterRow(String service,String instance,String name,MetricKind kind,String unit,String labelsJson,Double increase,Long resets,Long samples,Long firstMillis,Long lastMillis) {}
    private record GaugeRow(String service,String instance,String name,MetricKind kind,String unit,String labelsJson,Double mean,Long samples) {}
    private static BusinessException invalidResponse() { return new BusinessException("METRIC_DATA_INVALID","指标数据编码或查询结果无效，不视为空样本或零值",HttpStatus.BAD_GATEWAY); }
    private static BusinessException truncated() { return new BusinessException("METRIC_ANALYSIS_TRUNCATED","系列数超过上限，请缩小窗口或增加标签筛选",HttpStatus.UNPROCESSABLE_ENTITY); }
}
