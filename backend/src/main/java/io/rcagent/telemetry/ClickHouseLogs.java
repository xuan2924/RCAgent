package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import java.time.Instant;
import java.util.*;

@Repository
public class ClickHouseLogs implements LogStore {
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    public ClickHouseLogs(ClickHouseTransport transport,ObjectMapper json) { this.transport=transport; this.json=json; }
    private record Row(UUID eventId,long timestampMillis,String service,String instance,String severity,String message,String traceId,String spanId) {
        static Row from(LogEntry entry) { return new Row(entry.eventId(),entry.timestamp().toEpochMilli(),entry.service(),entry.instance(),entry.severity(),entry.message(),entry.traceId(),entry.spanId()); }
        LogEntry entry() { return new LogEntry(eventId,Instant.ofEpochMilli(timestampMillis),service,instance,severity,message,traceId,spanId); }
    }
    public void append(List<LogEntry> entries) {
        if (entries.isEmpty()) return;
        try {
            var statement=new StringBuilder("INSERT INTO logs (eventId,timestampMillis,service,instance,severity,message,traceId,spanId) FORMAT JSONEachRow\n");
            for (var entry : entries) statement.append(json.writeValueAsString(Row.from(entry))).append('\n');
            String response=transport.insert(statement.toString());
            if (!response.isBlank()) throw new BusinessException("LOG_WRITE_FAILED","入库未确认，保留消息重试",HttpStatus.SERVICE_UNAVAILABLE);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("LOG_ENCODING_FAILED","日志编码失败，未确认消费",HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }
    public List<LogStore.Pattern> patterns(LogQuery query) {
        String sql="""
            WITH if(JSONHas(message,'timestampBasis') AND JSONHas(message,'body'),
                    if(JSONType(message,'body')='String',JSONExtractString(message,'body'),JSONExtractRaw(message,'body')),
                    message) AS bodyText
            SELECT replaceRegexpAll(bodyText,'[0-9]+','<n>') AS pattern,count() AS count,
                   min(bodyText) AS example FROM logs FINAL
            WHERE service={service:String} AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64}
              AND ({severity:String}='' OR severity={severity:String})
              AND ({instance:String}='' OR instance={instance:String})
              AND ({trace:String}='' OR traceId={trace:String})
              AND ({keyword:String}='' OR positionCaseInsensitiveUTF8(message,{keyword:String})>0)
            GROUP BY pattern ORDER BY count DESC,pattern ASC LIMIT {limit:UInt32} FORMAT JSONEachRow
            """;
        String result=transport.query(sql,Map.of("service",query.service(),"start",Long.toString(query.start().toEpochMilli()),
                "end",Long.toString(query.end().toEpochMilli()),"severity",Objects.requireNonNullElse(query.severity(),""),
                "instance",Objects.requireNonNullElse(query.instance(),""),"trace",Objects.requireNonNullElse(query.traceId(),""),
                "keyword",Objects.requireNonNullElse(query.keyword(),""),"limit",Integer.toString(query.limit())));
        try(var reader=json.readerFor(LogStore.Pattern.class).<LogStore.Pattern>readValues(result)) {
            return List.copyOf(reader.readAll());
        } catch(java.io.IOException e) {
            throw new BusinessException("LOG_QUERY_FAILED","日志模式聚合返回无效数据",HttpStatus.BAD_GATEWAY);
        }
    }
    public List<LogEntry> query(LogQuery query) {
        String sql="""
            SELECT eventId,timestampMillis,service,instance,severity,message,traceId,spanId FROM logs FINAL
            WHERE service={service:String} AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64}
              AND ({instance:String}='' OR instance={instance:String})
              AND ({keyword:String}='' OR positionCaseInsensitiveUTF8(message,{keyword:String})>0)
              AND ({trace:String}='' OR traceId={trace:String})
              AND ({severity:String}='' OR severity={severity:String})
            ORDER BY timestampMillis DESC,eventId DESC LIMIT {limit:UInt32} OFFSET {offset:UInt32} FORMAT JSONEachRow
            """;
        String result=transport.query(sql,Map.of("service",query.service(),"start",Long.toString(query.start().toEpochMilli()),
            "end",Long.toString(query.end().toEpochMilli()),"instance",Objects.requireNonNullElse(query.instance(),""),
            "keyword",Objects.requireNonNullElse(query.keyword(),""),"trace",Objects.requireNonNullElse(query.traceId(),""),
            "severity",Objects.requireNonNullElse(query.severity(),""),
            "limit",Integer.toString(query.limit()+1),"offset",Integer.toString(query.offset())));
        try (var reader=json.readerFor(Row.class).<Row>readValues(result)) {
            return reader.readAll().stream().map(Row::entry).toList();
        } catch (java.io.IOException e) {
            throw new BusinessException("LOG_QUERY_FAILED","日志查询返回无效数据，不视为空结果",HttpStatus.BAD_GATEWAY);
        }
    }
}
