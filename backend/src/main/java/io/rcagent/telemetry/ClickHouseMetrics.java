package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import java.time.Instant;
import java.util.*;

@Repository
public class ClickHouseMetrics implements MetricStore {
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    public ClickHouseMetrics(ClickHouseTransport transport,ObjectMapper json) { this.transport=transport; this.json=json; }
    public void append(List<MetricSample> samples) {
        if (samples.isEmpty()) return;
        try {
            var statement=new StringBuilder("INSERT INTO metrics (eventId,timestampMillis,service,instance,name,kind,unit,labels,value) FORMAT JSONEachRow\n");
            for (var sample:samples) {
                var row=Map.of("eventId",sample.eventId(),"timestampMillis",sample.timestamp().toEpochMilli(),"service",sample.service(),
                        "instance",sample.instance(),"name",sample.name(),"kind",sample.kind(),"unit",sample.unit(),
                        "labels",new TreeMap<>(sample.labels()),"value",sample.value());
                statement.append(json.writeValueAsString(row)).append('\n');
            }
            if (!transport.insert(statement.toString()).isBlank()) throw new BusinessException("METRIC_WRITE_FAILED","指标入库未确认，保留消息重试",HttpStatus.SERVICE_UNAVAILABLE);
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
    private record Selection(String sql,Map<String,String> parameters) {}
    private Selection selection(MetricQuery query) {
        boolean raw=query.aggregation()==MetricAggregation.RAW;
        String aggregate=switch (query.aggregation()) {
            case RAW -> "value";
            case AVG -> "avg(value)";
            case MIN -> "min(value)";
            case MAX -> "max(value)";
            case LAST -> "argMax(value,tuple(timestampMillis,eventId))";
        };
        String time=raw?"timestampMillis":"intDiv(timestampMillis,{bucketMillis:Int64})*{bucketMillis:Int64}";
        // Raw rows carry a native Map; rollups key on its canonical JSON (toJSONString of the sorted map).
        String rawLabelPredicate="AND ({labelKey:String}='' OR (mapContains(labels,{labelKey:String}) AND labels[{labelKey:String}]={labelValue:String})) ";
        String rollupLabelPredicate="AND ({labelKey:String}='' OR (JSONHas(labelsJson,{labelKey:String}) AND JSONExtractString(labelsJson,{labelKey:String})={labelValue:String})) ";
        String sql="SELECT service,instance,name,kind,unit,toJSONString(labels) AS labelsJson,"+time+" AS observedMillis,"+aggregate+" AS sampleValue,"
                +(raw?"toUInt64(1)":"count()")+" AS sampleCount FROM metrics FINAL "
                +"WHERE service={service:String} AND name={name:String} AND kind={kind:String} "
                +"AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} AND ({instance:String}='' OR instance={instance:String}) "
                +rawLabelPredicate
                +(raw?"":"GROUP BY service,instance,name,kind,unit,labelsJson,observedMillis ")
                +"ORDER BY observedMillis ASC,instance ASC,unit ASC,labelsJson ASC"+(raw?",eventId ASC":"")+" LIMIT {limit:UInt32} FORMAT JSONEachRow";
        // Only idempotent states on whole minutes: AVG remains raw FINAL under Kafka replay.
        if(query.kind()==MetricKind.GAUGE && Set.of(MetricAggregation.MIN,MetricAggregation.MAX,MetricAggregation.LAST).contains(query.aggregation())
                && query.start().toEpochMilli()%60000==0 && query.end().toEpochMilli()%60000==0 && query.bucketSeconds()%60==0) {
            String merge=switch(query.aggregation()) {
                case MIN -> "minMerge(minimum)";
                case MAX -> "maxMerge(maximum)";
                case LAST -> "argMaxMerge(latest)";
                default -> throw new IllegalStateException("Non-idempotent rollup");
            };
            String identity="service={service:String} AND name={name:String} AND kind={kind:String} AND ({instance:String}='' OR instance={instance:String}) ";
            String rollupFilter=identity+rollupLabelPredicate, rawFilter=identity+rawLabelPredicate;
            sql="WITH (SELECT min(startMillis) FROM metrics_1m_epoch) AS cutoff "
                    +"SELECT service,instance,name,kind,unit,labelsJson,intDiv(minuteMillis,{bucketMillis:Int64})*{bucketMillis:Int64} AS observedMillis,"
                    +merge+" AS sampleValue,uniqExactMerge(samples) AS sampleCount FROM ("
                    +"SELECT service,instance,name,kind,unit,labelsJson,minuteMillis,minimum,maximum,latest,samples FROM metrics_1m WHERE "
                    +rollupFilter+"AND minuteMillis>=cutoff AND minuteMillis>={start:Int64} AND minuteMillis<{end:Int64} UNION ALL "
                    +"SELECT service,instance,name,kind,unit,toJSONString(labels) AS labelsJson,intDiv(timestampMillis,60000)*60000 AS minuteMillis,"
                    +"minState(value) AS minimum,maxState(value) AS maximum,argMaxState(value,tuple(timestampMillis,eventId)) AS latest,uniqExactState(eventId) AS samples "
                    +"FROM metrics FINAL WHERE "+rawFilter+"AND timestampMillis<cutoff AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} "
                    +"GROUP BY service,instance,name,kind,unit,labelsJson,minuteMillis) "
                    +"GROUP BY service,instance,name,kind,unit,labelsJson,observedMillis ORDER BY observedMillis ASC,instance ASC,unit ASC,labelsJson ASC LIMIT {limit:UInt32} FORMAT JSONEachRow";
        }
        return new Selection(sql,Map.of("service",query.service(),"name",query.name(),"kind",query.kind().name(),
                "start",Long.toString(query.start().toEpochMilli()),"end",Long.toString(query.end().toEpochMilli()),
                "instance",Objects.requireNonNullElse(query.instance(),""),
                "labelKey",Objects.requireNonNullElse(query.labelKey(),""),
                "labelValue",Objects.requireNonNullElse(query.labelValue(),""),
                "bucketMillis",Long.toString(query.bucketSeconds()*1000L),"limit",Integer.toString(query.limit()+1)));
    }
    private List<MetricObservation> decode(String response) {
        try (var reader=json.readerFor(Row.class).<Row>readValues(response)) {
            var result=new ArrayList<MetricObservation>();
            for (var row:reader.readAll()) result.add(observation(row));
            return List.copyOf(result);
        } catch (java.io.IOException e) { throw invalidResponse(); }
    }
    private MetricObservation observation(Row row) throws java.io.IOException {
        if (row.observedMillis()==null || row.sampleValue()==null || !Double.isFinite(row.sampleValue()) || row.sampleCount()==null || row.sampleCount()<1
                || row.service()==null || row.instance()==null || row.name()==null || row.kind()==null || row.unit()==null || row.labelsJson()==null) throw invalidResponse();
        Map<String,String> labels=json.readValue(row.labelsJson(),new TypeReference<>() {});
        if(labels==null) throw invalidResponse();
        return new MetricObservation(Instant.ofEpochMilli(row.observedMillis()),new MetricIdentity(row.service(),row.instance(),row.name(),row.kind(),row.unit(),labels),row.sampleValue(),row.sampleCount());
    }
    private record Row(String service,String instance,String name,MetricKind kind,String unit,String labelsJson,Long observedMillis,Double sampleValue,Long sampleCount,Integer selectionIndex) {}
    private static BusinessException invalidResponse() { return new BusinessException("METRIC_DATA_INVALID","指标数据编码或查询结果无效，不视为空样本或零值",HttpStatus.BAD_GATEWAY); }
}
