package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.read.TelemetryTime;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.*;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** Bounded conversion rules, not a replacement for the official protobuf decoder. */
final class OtlpValues {
    static final int MAX_BYTES=512*1024, MAX_ITEMS=2000;
    static final int METRIC_ATTRIBUTES=32, SIGNAL_ATTRIBUTES=64;
    static final int METRIC_VALUE_LENGTH=512, SIGNAL_VALUE_LENGTH=4096;
    private static final List<String> RESOURCE_KEYS=List.of(
            "k8s.namespace.name","k8s.pod.name","k8s.deployment.name","service.version","deployment.environment");
    private final ObjectMapper json;
    OtlpValues(ObjectMapper json) { this.json=json; }
    record Identity(String service,String instance,Map<String,String> resource) {}
    static <T extends MessageLite> T parse(byte[] bytes,Parser<T> parser) throws IOException {
        if (bytes==null || bytes.length>MAX_BYTES) throw invalid("OTLP_MESSAGE_TOO_LARGE","OTLP 消息上限为 512 KiB");
        var input=CodedInputStream.newInstance(bytes); input.setRecursionLimit(32); input.setSizeLimit(MAX_BYTES);
        return parser.parseFrom(input);
    }
    Identity identity(Resource resource) {
        String service=requiredString(resource,"service.name");
        // Standard Kubernetes/OTel deployments often omit service.instance.id; fall back to a real pod identity.
        String instance=firstNonBlank(optionalString(resource,"service.instance.id"),
                optionalString(resource,"k8s.pod.name"),optionalString(resource,"host.name"),"unknown");
        if (!service.matches("[a-zA-Z0-9._:-]{1,128}") || instance.length()>128)
            throw invalid("OTLP_RESOURCE_INVALID","必须提供有效 service.name；实例标识最长 128 字符");
        var resourceAttributes=new TreeMap<String,String>();
        for (String key:RESOURCE_KEYS) {
            String value=optionalString(resource,key);
            if (value!=null && !value.isBlank()) resourceAttributes.put(key,value);
        }
        return new Identity(service,instance,resourceAttributes);
    }
    private String requiredString(Resource resource,String name) {
        String value=optionalString(resource,name);
        if (value==null) throw invalid("OTLP_RESOURCE_INVALID","必须提供 "+name);
        return value;
    }
    private String optionalString(Resource resource,String name) {
        var matches=resource.getAttributesList().stream().filter(attribute -> attribute.getKey().equals(name)).toList();
        if (matches.isEmpty()) return null;
        if (matches.size()!=1 || matches.getFirst().getValue().getValueCase()!=AnyValue.ValueCase.STRING_VALUE)
            throw invalid("OTLP_RESOURCE_INVALID","资源身份属性必须唯一且为字符串");
        return matches.getFirst().getValue().getStringValue();
    }
    private static String firstNonBlank(String... candidates) {
        for (String candidate:candidates) if (candidate!=null && !candidate.isBlank()) return candidate;
        return "unknown";
    }
    /** Keeps high-value resource attributes alongside signal attributes so k8s.* and service.version reach storage. */
    void resource(Identity identity,Map<String,String> target,boolean metric) {
        for (var entry:identity.resource().entrySet()) {
            String key=metric?"resource_"+normalizeMetricKey(entry.getKey()):"resource."+entry.getKey();
            unique(target,key,entry.getValue());
        }
        int limit=metric?METRIC_ATTRIBUTES:SIGNAL_ATTRIBUTES;
        if (target.size()>limit) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","属性超过内部模型预算");
    }
    Map<String,String> attributes(List<KeyValue> attributes,boolean metric) {
        int limit=metric?METRIC_ATTRIBUTES:SIGNAL_ATTRIBUTES, valueLimit=metric?METRIC_VALUE_LENGTH:SIGNAL_VALUE_LENGTH;
        if (attributes.size()>limit) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","属性超过内部模型预算");
        var result=new TreeMap<String,String>();
        for (var attribute:attributes) {
            String key=attribute.getKey();
            if (metric) key=normalizeMetricKey(key);
            String value=text(attribute.getValue());
            if (key.isBlank() || key.length()>128 || value.length()>valueLimit)
                throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","属性名称或值超过内部模型限制");
            unique(result,key,value);
        }
        if (metric && !attributes.isEmpty()) {
            // Normalized display keys are not an injective identity mapping across messages.
            unique(result,"otel_attribute_keys",OtlpAttributeIdentity.digest(attributes.stream().map(KeyValue::getKey).toList()));
        }
        return result;
    }
    void scope(Map<String,String> attributes,InstrumentationScope scope,String schema,boolean metric) {
        String prefix=metric?"otel_scope_":"otel.scope.";
        if (!scope.getName().isEmpty()) unique(attributes,prefix+"name",scope.getName());
        if (!scope.getVersion().isEmpty()) unique(attributes,prefix+"version",scope.getVersion());
        if (!schema.isEmpty()) unique(attributes,prefix+"schema_url",schema);
        for (var entry:attributes(scope.getAttributesList(),metric).entrySet()) unique(attributes,prefix+"attr_"+entry.getKey(),entry.getValue());
        if (attributes.size()>(metric?METRIC_ATTRIBUTES:SIGNAL_ATTRIBUTES)) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","包含 scope 后属性超过内部模型预算");
    }
    private static String normalizeMetricKey(String key) {
        String normalized=key.replaceAll("[^a-zA-Z0-9_]","_");
        return !normalized.isEmpty() && Character.isDigit(normalized.charAt(0))?"_"+normalized:normalized;
    }
    static void unique(Map<String,String> target,String key,String value) {
        if (target.putIfAbsent(key,value)!=null) throw invalid("OTLP_ATTRIBUTE_COLLISION","属性重名或规范化冲突，未覆盖原值");
    }
    String text(AnyValue value) {
        Object converted=value(value);
        return converted instanceof String text?text:encode(converted);
    }
    Object value(AnyValue value) {
        return switch (value.getValueCase()) {
            case STRING_VALUE -> value.getStringValue();
            case BOOL_VALUE -> value.getBoolValue();
            case INT_VALUE -> value.getIntValue();
            case DOUBLE_VALUE -> value.getDoubleValue();
            case BYTES_VALUE -> "base64:"+Base64.getEncoder().encodeToString(value.getBytesValue().toByteArray());
            case ARRAY_VALUE -> value.getArrayValue().getValuesList().stream().map(this::value).toList();
            case KVLIST_VALUE -> {
                var map=new TreeMap<String,Object>();
                for (var entry:value.getKvlistValue().getValuesList()) {
                    if (map.containsKey(entry.getKey())) throw invalid("OTLP_ATTRIBUTE_COLLISION","结构化值包含重复键");
                    map.put(entry.getKey(),value(entry.getValue()));
                }
                yield map;
            }
            case VALUE_NOT_SET -> null;
            case STRING_VALUE_STRINDEX -> throw invalid("OTLP_VALUE_UNSUPPORTED","不支持脱离字符串表的索引值");
        };
    }
    String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw invalid("OTLP_VALUE_INVALID","OTLP 值无法编码"); }
    }
    UUID identity(Object... parts) { return UUID.nameUUIDFromBytes(encode(Arrays.asList(parts)).getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    static Instant time(long nanos,boolean end) {
        if (nanos<=0) throw invalid("OTLP_TIME_INVALID","缺失或超出支持范围的观测时间");
        Instant time=Instant.ofEpochSecond(0,nanos);
        if (!(end?TelemetryTime.supportedEnd(time):TelemetryTime.supported(time))) throw invalid("OTLP_TIME_INVALID","观测时间超出 TTL 安全范围");
        return time;
    }
    static String id(ByteString bytes,int length,boolean optional) {
        boolean zero=allZero(bytes);
        if (optional && (bytes.isEmpty() || bytes.size()==length && zero)) return null;
        if (bytes.size()!=length || zero) throw invalid("OTLP_ID_INVALID","Trace/Span 标识长度或零值无效");
        return HexFormat.of().formatHex(bytes.toByteArray());
    }
    private static boolean allZero(ByteString bytes) { for (byte value:bytes) if (value!=0) return false; return true; }
    static <T> void add(List<T> output,T value) {
        if (output.size()>=MAX_ITEMS) throw invalid("OTLP_EXPANSION_LIMIT","映射展开超过 500 条，请减小 Collector 批次或直方图边界数量");
        output.add(value);
    }
    static BusinessException invalid(String code,String message) { return new BusinessException(code,message,HttpStatus.BAD_REQUEST); }
}
