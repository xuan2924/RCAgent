package io.rcagent.telemetry.logs;

import io.rcagent.telemetry.storage.ClickHouseTransport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import java.time.Instant;
import java.util.*;

@Repository
public class ClickHouseLogs implements LogStore {
    private static final String SELECT_COLUMNS="eventId,timestampMillis,service,instance,severity,bodyJson,attributesJson,protocolJson,traceId,spanId";
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    public ClickHouseLogs(ClickHouseTransport transport,ObjectMapper json) { this.transport=transport; this.json=json; }

    /** Body and structured attributes are separate columns; protocol metadata keeps read-time reconstruction exact. */
    private record InsertRow(UUID eventId,long timestampMillis,String service,String instance,String severity,
                             String body,String bodyJson,String attributesJson,String protocolJson,String traceId,String spanId) {
        static InsertRow from(LogEntry entry,Decomposed decomposed) {
            return new InsertRow(entry.eventId(),entry.timestamp().toEpochMilli(),entry.service(),entry.instance(),entry.severity(),
                    decomposed.body(),decomposed.bodyJson(),decomposed.attributesJson(),decomposed.protocolJson(),entry.traceId(),entry.spanId());
        }
    }
    private record Decomposed(String body,String bodyJson,String attributesJson,String protocolJson) {}
    private record Row(UUID eventId,long timestampMillis,String service,String instance,String severity,
                       String bodyJson,String attributesJson,String protocolJson,String traceId,String spanId) {
        LogEntry entry(ClickHouseLogs owner) { return new LogEntry(eventId,Instant.ofEpochMilli(timestampMillis),service,instance,severity,
                owner.envelope(bodyJson,attributesJson,protocolJson),traceId,spanId); }
    }

    public void append(List<LogEntry> entries) {
        if (entries.isEmpty()) return;
        try {
            var rows=new java.util.ArrayList<String>(entries.size());
            for (var entry : entries) rows.add(json.writeValueAsString(InsertRow.from(entry,decompose(entry))));
            transport.insertRows("logs","eventId,timestampMillis,service,instance,severity,body,bodyJson,attributesJson,protocolJson,traceId,spanId",rows);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("LOG_ENCODING_FAILED","日志编码失败，未确认消费",HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private Decomposed decompose(LogEntry entry) throws com.fasterxml.jackson.core.JsonProcessingException {
        JsonNode node;
        try { node=json.readTree(entry.message()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException notJson) { node=null; }
        if (node!=null && node.isObject() && (node.has("body") || node.has("attributes") || node.has("timestampBasis"))) {
            JsonNode body=node.get("body");
            String bodyText=body==null?"":body.isTextual()?body.asText():body.toString();
            var protocol=json.createObjectNode();
            node.fields().forEachRemaining(field -> {
                if (!field.getKey().equals("body") && !field.getKey().equals("attributes")) protocol.set(field.getKey(),field.getValue());
            });
            JsonNode attributes=node.get("attributes");
            return new Decomposed(bodyText,body==null?"null":body.toString(),
                    attributes==null?"{}":attributes.toString(),protocol.toString());
        }
        // Plain text is stored verbatim and reconstructed without wrapping it in a JSON envelope.
        return new Decomposed(entry.message(),json.writeValueAsString(entry.message()),"{}","{}");
    }

    private String envelope(String bodyJson,String attributesJson,String protocolJson) {
        try {
            JsonNode body=json.readTree(bodyJson);
            JsonNode attributes=json.readTree(attributesJson);
            JsonNode protocol=json.readTree(protocolJson);
            boolean hasProtocol=protocol!=null && protocol.isObject() && !protocol.isEmpty();
            boolean hasAttributes=attributes!=null && attributes.isObject() && !attributes.isEmpty();
            if (!hasProtocol && !hasAttributes) {
                return body==null?"":body.isTextual()?body.asText():body.toString();
            }
            var fields=new TreeMap<String,JsonNode>();
            fields.put("attributes",attributes==null?json.createObjectNode():attributes);
            fields.put("body",body==null?NullNode.instance:body);
            if (protocol!=null && protocol.isObject()) protocol.fields().forEachRemaining(field -> fields.put(field.getKey(),field.getValue()));
            return json.writeValueAsString(fields);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("LOG_DATA_INVALID","日志存储内容无法还原，不将损坏数据当作空正文",HttpStatus.BAD_GATEWAY);
        }
    }

    public List<LogStore.Pattern> patterns(LogQuery query) {
        // Masking happens inside ClickHouse before GROUP BY so high-cardinality ids cannot explode the result.
        String sql="""
            SELECT replaceRegexpAll(
                       replaceRegexpAll(
                           replaceRegexpAll(
                               replaceRegexpAll(
                                   replaceRegexpAll(
                                       replaceRegexpAll(bodyLower,
                                           '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}','<uuid>'),
                                       '[0-9a-f]{16,}','<hex>'),
                                   '[0-9]{4}-[0-9]{2}-[0-9]{2}[ t][0-9]{2}:[0-9]{2}:[0-9]{2}(\\\\.[0-9]+)?z?','<time>'),
                               '[0-9]{1,3}(\\\\.[0-9]{1,3}){3}','<ip>'),
                           '/[a-z0-9_-]{8,}','/<id>'),
                       '[0-9]+','<n>') AS pattern,count() AS count,min(body) AS example FROM logs FINAL
            WHERE ({service:String}='' OR service={service:String}) AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64}
              AND ({severity:String}='' OR severity={severity:String})
              AND ({instance:String}='' OR instance={instance:String})
              AND ({trace:String}='' OR traceId={trace:String})
              AND ({keyword:String}='' OR bodyLower LIKE {keywordPattern:String})
            GROUP BY pattern ORDER BY count DESC,pattern ASC LIMIT {limit:UInt32} FORMAT JSONEachRow
            """;
        String result=transport.query(sql,Map.of("service",Objects.requireNonNullElse(query.service(),""),"start",Long.toString(query.start().toEpochMilli()),
                "end",Long.toString(query.end().toEpochMilli()),"severity",Objects.requireNonNullElse(query.severity(),""),
                "instance",Objects.requireNonNullElse(query.instance(),""),"trace",Objects.requireNonNullElse(query.traceId(),""),
                "keyword",Objects.requireNonNullElse(query.keyword(),""),"keywordPattern",likePattern(query.keyword()),
                "limit",Integer.toString(query.limit())));
        try(var reader=json.readerFor(LogStore.Pattern.class).<LogStore.Pattern>readValues(result)) {
            return List.copyOf(reader.readAll());
        } catch(java.io.IOException e) {
            throw new BusinessException("LOG_QUERY_FAILED","日志模式聚合返回无效数据",HttpStatus.BAD_GATEWAY);
        }
    }

    public List<LogEntry> query(LogQuery query) {
        String sql="SELECT "+SELECT_COLUMNS+" FROM logs FINAL "
            +"WHERE ({service:String}='' OR service={service:String}) AND timestampMillis>={start:Int64} AND timestampMillis<{end:Int64} "
            +"AND ({instance:String}='' OR instance={instance:String}) "
            +"AND ({keyword:String}='' OR bodyLower LIKE {keywordPattern:String}) "
            +"AND ({trace:String}='' OR traceId={trace:String}) "
            +"AND ({severity:String}='' OR severity={severity:String}) "
            +"ORDER BY timestampMillis DESC,eventId DESC LIMIT {limit:UInt32} OFFSET {offset:UInt32} FORMAT JSONEachRow";
        String result=transport.query(sql,Map.of("service",Objects.requireNonNullElse(query.service(),""),"start",Long.toString(query.start().toEpochMilli()),
            "end",Long.toString(query.end().toEpochMilli()),"instance",Objects.requireNonNullElse(query.instance(),""),
            "keyword",Objects.requireNonNullElse(query.keyword(),""),"keywordPattern",likePattern(query.keyword()),
            "trace",Objects.requireNonNullElse(query.traceId(),""),"severity",Objects.requireNonNullElse(query.severity(),""),
            "limit",Integer.toString(query.limit()+1),"offset",Integer.toString(query.offset())));
        try (var reader=json.readerFor(Row.class).<Row>readValues(result)) {
            return reader.readAll().stream().map(row -> row.entry(this)).toList();
        } catch (java.io.IOException e) {
            throw new BusinessException("LOG_QUERY_FAILED","日志查询返回无效数据，不视为空结果",HttpStatus.BAD_GATEWAY);
        }
    }

    /** tokenbf_v1 can serve LIKE, so the materialized lowercase body actually prunes granules. */
    private static String likePattern(String keyword) {
        if (keyword==null || keyword.isEmpty()) return "%";
        String escaped=keyword.toLowerCase(Locale.ROOT).replace("\\","\\\\").replace("%","\\%").replace("_","\\_");
        return "%"+escaped+"%";
    }
}
