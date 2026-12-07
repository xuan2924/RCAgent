package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.TraceSpan;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import io.rcagent.common.BusinessException;
import static io.rcagent.telemetry.ingest.OtlpValues.*;

/** OTLP protobuf projection; callers apply the existing ingestion validators before storage. */
@Component
public class OtlpDecoder {
    private final OtlpValues values;
    public OtlpDecoder(ObjectMapper json) { values=new OtlpValues(json); }
    public List<LogEntry> logs(byte[] bytes) throws IOException {
        return logs(bytes,rows -> {},(index,error) -> { throw error; });
    }
    /** Per-record isolation: an invalid record is reported with its ordinal and does not affect its siblings. */
    List<LogEntry> logs(byte[] bytes,BiConsumer<Integer,BusinessException> reject) throws IOException {
        return logs(bytes,rows -> {},reject);
    }
    List<LogEntry> logs(byte[] bytes,Consumer<List<LogEntry>> validate,BiConsumer<Integer,BusinessException> reject) throws IOException {
        var request=parse(bytes,ExportLogsServiceRequest.parser()); var result=new ArrayList<LogEntry>(); int ordinal=0;
        for (var resource:request.getResourceLogsList()) {
            if (resource.getScopeLogsList().stream().allMatch(scope -> scope.getLogRecordsCount()==0)) continue;
            Identity identity=null; BusinessException identityError=null;
            try { identity=values.identity(resource.getResource()); } catch (BusinessException invalid) { identityError=invalid; }
            for (var scope:resource.getScopeLogsList()) for (var record:scope.getLogRecordsList()) {
                LogEntry entry;
                try {
                if (identityError!=null) throw identityError;
                boolean observed=record.getTimeUnixNano()==0;
                var time=time(observed?record.getObservedTimeUnixNano():record.getTimeUnixNano(),false);
                var attributes=values.attributes(record.getAttributesList(),false);
                values.resource(identity,attributes,false);
                var details=new TreeMap<String,Object>();
                details.put("body",values.value(record.getBody())); details.put("attributes",attributes);
                details.put("scope",scope.getScope().getName()); details.put("scopeVersion",scope.getScope().getVersion());
                details.put("scopeAttributes",values.attributes(scope.getScope().getAttributesList(),false)); details.put("scopeSchemaUrl",scope.getSchemaUrl());
                details.put("eventName",record.getEventName()); details.put("flags",Integer.toUnsignedLong(record.getFlags()));
                details.put("eventTimeUnixNano",Long.toUnsignedString(record.getTimeUnixNano()));
                details.put("observedTimeUnixNano",Long.toUnsignedString(record.getObservedTimeUnixNano()));
                details.put("timestampBasis",observed?"OBSERVED_TIME":"EVENT_TIME"); details.put("severityText",record.getSeverityText());
                details.put("droppedAttributes",Integer.toUnsignedLong(record.getDroppedAttributesCount()));
                String message=values.encode(details);
                if (message.getBytes(StandardCharsets.UTF_8).length>16384) throw invalid("OTLP_LOG_TOO_LARGE","映射后的日志超过 16 KiB");
                String trace=id(record.getTraceId(),16,true), span=id(record.getSpanId(),8,true), severity=severity(record.getSeverityNumberValue(),record.getSeverityText());
                UUID event=values.identity("otlp-log-v1",identity.service(),identity.instance(),time.toString(),severity,message,trace,span);
                if (attributes.containsKey("rcagent.event_id")) {
                    String supplied=attributes.get("rcagent.event_id");
                    try { event=UUID.fromString(supplied); if (!event.toString().equalsIgnoreCase(supplied)) throw new IllegalArgumentException(); }
                    catch (IllegalArgumentException invalid) { throw invalid("OTLP_EVENT_ID_INVALID","rcagent.event_id 必须为 UUID"); }
                }
                entry=new LogEntry(event,time.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),identity.service(),identity.instance(),severity,message,trace,span);
                validate.accept(List.of(entry));
                } catch (BusinessException invalid) { reject.accept(ordinal++,invalid); continue; }
                ordinal++;
                add(result,entry);
            }
        }
        return List.copyOf(result);
    }
    public List<MetricSample> metrics(byte[] bytes) throws IOException {
        return metrics(bytes, rows -> {}, (index, error) -> { throw error; });
    }
    List<MetricSample> metrics(byte[] bytes, Consumer<List<MetricSample>> validate,
                               BiConsumer<Integer,BusinessException> reject) throws IOException {
        return new OtlpMetrics(values).decode(parse(bytes,ExportMetricsServiceRequest.parser()),validate,reject);
    }
    public List<TraceSpan> spans(byte[] bytes) throws IOException {
        return spans(bytes,rows -> {},(index,error) -> { throw error; });
    }
    /** Per-span isolation: an invalid span is reported with its ordinal and does not affect its siblings. */
    List<TraceSpan> spans(byte[] bytes,BiConsumer<Integer,BusinessException> reject) throws IOException {
        return spans(bytes,rows -> {},reject);
    }
    List<TraceSpan> spans(byte[] bytes,Consumer<List<TraceSpan>> validate,BiConsumer<Integer,BusinessException> reject) throws IOException {
        var request=parse(bytes,ExportTraceServiceRequest.parser()); var result=new ArrayList<TraceSpan>(); int ordinal=0;
        for (var resource:request.getResourceSpansList()) {
            if (resource.getScopeSpansList().stream().allMatch(scope -> scope.getSpansCount()==0)) continue;
            Identity identity=null; BusinessException identityError=null;
            try { identity=values.identity(resource.getResource()); } catch (BusinessException invalid) { identityError=invalid; }
            for (var scope:resource.getScopeSpansList()) for (var span:scope.getSpansList()) {
                TraceSpan entry;
                try {
                if (identityError!=null) throw identityError;
                var attributes=values.attributes(span.getAttributesList(),false); values.scope(attributes,scope.getScope(),scope.getSchemaUrl(),false);
                values.resource(identity,attributes,false);
                exceptionEvents(attributes,span.getEventsList());
                count(attributes,"otel.events_count",span.getEventsCount()); count(attributes,"otel.links_count",span.getLinksCount());
                count(attributes,"otel.dropped_attributes_count",span.getDroppedAttributesCount());
                count(attributes,"otel.dropped_events_count",span.getDroppedEventsCount()); count(attributes,"otel.dropped_links_count",span.getDroppedLinksCount());
                var kind=switch(span.getKindValue()) {
                    case 0,1 -> SpanKind.INTERNAL; case 2 -> SpanKind.SERVER; case 3 -> SpanKind.CLIENT; case 4 -> SpanKind.PRODUCER; case 5 -> SpanKind.CONSUMER;
                    default -> throw invalid("OTLP_SPAN_KIND_INVALID","未知 Span kind");
                };
                var status=switch(span.getStatus().getCodeValue()) {
                    case 0 -> SpanStatus.UNSET; case 1 -> SpanStatus.OK; case 2 -> SpanStatus.ERROR;
                    default -> throw invalid("OTLP_SPAN_STATUS_INVALID","未知 Span status");
                };
                entry=new TraceSpan(id(span.getTraceId(),16,false),id(span.getSpanId(),8,false),id(span.getParentSpanId(),8,true),identity.service(),identity.instance(),span.getName(),kind,
                        time(span.getStartTimeUnixNano(),false),time(span.getEndTimeUnixNano(),true),status,span.getStatus().getMessage(),attributes);
                validate.accept(List.of(entry));
                } catch (BusinessException invalid) { reject.accept(ordinal++,invalid); continue; }
                ordinal++;
                add(result,entry);
            }
        }
        return List.copyOf(result);
    }
    private void count(Map<String,String> attributes,String key,int count) { if (count!=0) unique(attributes,key,Integer.toUnsignedString(count)); }
    /** Exception events are the most reliable error evidence in a span; keep them bounded instead of dropping them. */
    private void exceptionEvents(Map<String,String> attributes,List<io.opentelemetry.proto.trace.v1.Span.Event> events) {
        for (var event:events) {
            if (!"exception".equals(event.getName())) continue;
            for (var attribute:event.getAttributesList()) {
                String key=attribute.getKey();
                if (!Set.of("exception.type","exception.message","exception.stacktrace").contains(key)) continue;
                String value=values.text(attribute.getValue());
                int limit="exception.stacktrace".equals(key)?4096:512;
                attributes.putIfAbsent(key,value.length()>limit?value.substring(0,limit):value);
            }
            if (attributes.size()>SIGNAL_ATTRIBUTES) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","异常事件属性超过内部模型预算");
            return;
        }
    }
    private String severity(int number,String text) {
        if (number>=1 && number<=24) return new String[]{"TRACE","DEBUG","INFO","WARN","ERROR","FATAL"}[(number-1)/4];
        if (number==0 && Set.of("TRACE","DEBUG","INFO","WARN","ERROR","FATAL").contains(text.toUpperCase(Locale.ROOT))) return text.toUpperCase(Locale.ROOT);
        throw invalid("OTLP_SEVERITY_INVALID","日志等级未提供或无法映射，不默认解释为 INFO");
    }
}
