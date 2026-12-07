package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.core.type.TypeReference;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.*;

@Repository
public class ClickHouseSpans implements SpanStore {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(ClickHouseSpans.class);
    private static final String COLUMNS="traceId,spanId,parentSpanId,service,instance,name,kind,startNanos,endNanos,status,statusMessage,attributesJson";
    private final java.util.concurrent.atomic.AtomicLong rejectedRows=new java.util.concurrent.atomic.AtomicLong();
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    private final Validator validator;
    public ClickHouseSpans(ClickHouseTransport transport,ObjectMapper json,Validator validator) { this.transport=transport; this.json=json; this.validator=validator; }
    public void append(List<TraceSpan> spans) {
        if (spans.isEmpty()) return;
        try {
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            var rows=new ArrayList<String>(spans.size());
            for (var span:spans) {
                var row=new Row(span.traceId(),span.spanId(),Objects.requireNonNullElse(span.parentSpanId(),""),span.service(),span.instance(),span.name(),span.kind(),
                        nanos(span.start()),nanos(span.end()),span.status(),span.statusMessage(),json.writeValueAsString(new TreeMap<>(span.attributes())));
                ObjectNode document=json.valueToTree(row);
                document.put("contentHash",HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(document))));
                rows.add(json.writeValueAsString(document));
            }
            transport.insertRows("spans",COLUMNS+",contentHash",rows);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | java.security.NoSuchAlgorithmException e) { throw invalidResponse(); }
    }
    public List<TraceSpan> trace(TraceWindow query) {
        String sql="SELECT "+COLUMNS+" FROM spans FINAL WHERE traceId={traceId:String} AND startNanos>={start:Int64} AND startNanos<{end:Int64} "
                +"ORDER BY startNanos,spanId,contentHash LIMIT {limit:UInt32} FORMAT JSONEachRow";
        String response=transport.query(sql,Map.of("traceId",query.traceId(),"start",Long.toString(nanos(query.start())),"end",Long.toString(nanos(query.end())),"limit",Integer.toString(TraceAssembly.MAX_VARIANTS+1)));
        return decodeSpans(response,Set.of(query.traceId()),query.start(),query.end());
    }
    public List<TraceSpan> select(SpanSelection query) {
        if (query.traceIds().isEmpty()) return List.of();
        if (query.traceIds().size()>100 || query.limit()<1 || query.limit()>2000
                || query.traceIds().stream().anyMatch(id -> !id.matches("(?!0{32}$)[0-9a-f]{32}"))) throw invalidResponse();
        String sql="SELECT "+COLUMNS+" FROM spans FINAL WHERE traceId IN {traceIds:Array(String)} AND startNanos>={start:Int64} AND startNanos<{end:Int64} "
                +"ORDER BY traceId,startNanos,spanId,contentHash LIMIT {limit:UInt32} FORMAT JSONEachRow";
        String ids="['"+String.join("','",query.traceIds())+"']";
        String response=transport.query(sql,Map.of("traceIds",ids,"start",Long.toString(nanos(query.start())),"end",Long.toString(nanos(query.end())),"limit",Integer.toString(query.limit()+1)));
        return decodeSpans(response,Set.copyOf(query.traceIds()),query.start(),query.end());
    }
    private List<TraceSpan> decodeSpans(String response,Set<String> allowed,Instant start,Instant end) {
        try (var reader=json.readerFor(Row.class).<Row>readValues(response)) {
            var result=new ArrayList<TraceSpan>();
            for (var row:reader.readAll()) {
                if (row.startNanos()==null || row.endNanos()==null || row.parentSpanId()==null || row.attributesJson()==null) throw rejected();
                Map<String,String> attributes=json.readValue(row.attributesJson(),new TypeReference<>() {});
                var span=new TraceSpan(row.traceId(),row.spanId(),row.parentSpanId().isEmpty()?null:row.parentSpanId(),row.service(),row.instance(),row.name(),row.kind(),
                        Instant.ofEpochSecond(0,row.startNanos()),Instant.ofEpochSecond(0,row.endNanos()),row.status(),row.statusMessage(),attributes);
                if (!validator.validate(span).isEmpty() || !allowed.contains(span.traceId()) || span.start().isBefore(start) || !span.start().isBefore(end)) throw rejected();
                result.add(span);
            }
            return List.copyOf(result);
        } catch (java.io.IOException e) { throw invalidResponse(); }
    }
    public List<TraceMatch> search(TraceSearch query) {
        String sql="SELECT traceId,min(startNanos) AS firstNanos,max(endNanos) AS lastNanos,uniqExact(spanId) AS matchedSpanCount,"
                // No FINAL: min/max/uniqExact are replay-invariant, and FINAL would bypass the by_service_time projection.
                +"uniqExactIf(spanId,status='ERROR') AS matchedErrorCount FROM spans "
                +"WHERE service={service:String} AND ({instance:String}='' OR instance={instance:String}) "
                +"AND startNanos>={start:Int64} AND startNanos<{end:Int64} AND ({keyword:String}='' OR positionCaseInsensitiveUTF8(name,{keyword:String})>0) "
                +"AND ({status:String}='' OR status={status:String}) AND ({operation:String}='' OR name={operation:String}) "
                +"AND (endNanos-startNanos)>={minDurationNanos:Int64} "
                +"GROUP BY traceId ORDER BY firstNanos DESC,traceId LIMIT {limit:UInt32} FORMAT JSONEachRow";
        String response=transport.query(sql,Map.of("service",query.service(),"instance",Objects.requireNonNullElse(query.instance(),""),"keyword",Objects.requireNonNullElse(query.keyword(),""),
                "status",query.status()==null?"":query.status().name(),"operation",Objects.requireNonNullElse(query.operationName(),""),
                "minDurationNanos",Long.toString((query.minDurationMs()==null?0L:query.minDurationMs())*1_000_000L),
                "start",Long.toString(nanos(query.start())),"end",Long.toString(nanos(query.end())),"limit",Integer.toString(query.limit()+1)));
        try (var reader=json.readerFor(MatchRow.class).<MatchRow>readValues(response)) {
            var result=new ArrayList<TraceMatch>();
            for (var row:reader.readAll()) {
                if (row.traceId()==null || !row.traceId().matches("(?!0{32}$)[0-9a-f]{32}") || row.firstNanos()==null || row.lastNanos()==null
                        || row.matchedSpanCount()==null || row.matchedSpanCount()<1 || row.matchedErrorCount()==null || row.matchedErrorCount()<0 || row.matchedErrorCount()>row.matchedSpanCount()) throw invalidResponse();
                var first=Instant.ofEpochSecond(0,row.firstNanos()); var last=Instant.ofEpochSecond(0,row.lastNanos());
                if (!TelemetryTime.supported(first) || !TelemetryTime.supportedEnd(last) || last.isBefore(first)) throw invalidResponse();
                result.add(new TraceMatch(row.traceId(),first,last,row.matchedSpanCount(),row.matchedErrorCount()));
            }
            return List.copyOf(result);
        } catch (java.io.IOException e) { throw invalidResponse(); }
    }
    private static long nanos(Instant time) { return Math.addExact(Math.multiplyExact(time.getEpochSecond(),1_000_000_000L),time.getNano()); }
    private record Row(String traceId,String spanId,String parentSpanId,String service,String instance,String name,SpanKind kind,Long startNanos,Long endNanos,SpanStatus status,String statusMessage,String attributesJson) {}
    private record MatchRow(String traceId,Long firstNanos,Long lastNanos,Long matchedSpanCount,Long matchedErrorCount) {}
    /** Historical dirty rows remain rejected on read, but the count is observable instead of silently poisoning a window. */
    private BusinessException rejected() {
        long count=rejectedRows.incrementAndGet();
        if (count==1 || count%100==0) log.warn("SPAN_DATA_INVALID rejected historical span rows={}",count);
        return invalidResponse();
    }
    private static BusinessException invalidResponse() { return new BusinessException("SPAN_DATA_INVALID","Span 编码或查询结果无效，不将损坏数据当作无异常",HttpStatus.BAD_GATEWAY); }
}
