package io.rcagent.telemetry;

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
    static final int MAX_BYTES=512*1024, MAX_ITEMS=500;
    private final ObjectMapper json;
    OtlpValues(ObjectMapper json) { this.json=json; }
    record Identity(String service,String instance) {}
    static <T extends MessageLite> T parse(byte[] bytes,Parser<T> parser) throws IOException {
        if (bytes==null || bytes.length>MAX_BYTES) throw invalid("OTLP_MESSAGE_TOO_LARGE","OTLP 消息上限为 512 KiB");
        var input=CodedInputStream.newInstance(bytes); input.setRecursionLimit(32); input.setSizeLimit(MAX_BYTES);
        return parser.parseFrom(input);
    }
    Identity identity(Resource resource) {
        String service=resourceString(resource,"service.name"), instance=resourceString(resource,"service.instance.id");
        if (!service.matches("[a-zA-Z0-9._:-]{1,128}") || instance.isBlank() || instance.length()>128)
            throw invalid("OTLP_RESOURCE_INVALID","必须提供有效 service.name 与 service.instance.id");
        return new Identity(service,instance);
    }
    private String resourceString(Resource resource,String name) {
        var matches=resource.getAttributesList().stream().filter(attribute -> attribute.getKey().equals(name)).toList();
        if (matches.size()!=1 || matches.getFirst().getValue().getValueCase()!=AnyValue.ValueCase.STRING_VALUE)
            throw invalid("OTLP_RESOURCE_INVALID","资源身份属性必须唯一且为字符串");
        return matches.getFirst().getValue().getStringValue();
    }
    Map<String,String> attributes(List<KeyValue> attributes,boolean metric) {
        int limit=metric?16:32, valueLimit=metric?256:512;
        if (attributes.size()>limit) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","属性超过内部模型预算");
        var result=new TreeMap<String,String>();
        for (var attribute:attributes) {
            String key=attribute.getKey();
            if (metric) { key=key.replaceAll("[^a-zA-Z0-9_]","_"); if (!key.isEmpty() && Character.isDigit(key.charAt(0))) key="_"+key; }
            String value=text(attribute.getValue());
            if (key.isBlank() || key.length()>(metric?64:128) || value.length()>valueLimit)
                throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","属性名称或值超过内部模型限制");
            unique(result,key,value);
        }
        if (metric && !attributes.isEmpty()) {
            // Normalized display keys are not an injective identity mapping across messages.
            String originalKeys=encode(attributes.stream().map(KeyValue::getKey).sorted().toList());
            try {
                String digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(originalKeys.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                unique(result,"otel_attribute_keys",digest);
            } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        }
        return result;
    }
    void scope(Map<String,String> attributes,InstrumentationScope scope,String schema,boolean metric) {
        String prefix=metric?"otel_scope_":"otel.scope.";
        if (!scope.getName().isEmpty()) unique(attributes,prefix+"name",scope.getName());
        if (!scope.getVersion().isEmpty()) unique(attributes,prefix+"version",scope.getVersion());
        if (!schema.isEmpty()) unique(attributes,prefix+"schema_url",schema);
        for (var entry:attributes(scope.getAttributesList(),metric).entrySet()) unique(attributes,prefix+"attr_"+entry.getKey(),entry.getValue());
        if (attributes.size()>(metric?16:32)) throw invalid("OTLP_ATTRIBUTES_TOO_LARGE","包含 scope 后属性超过内部模型预算");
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
