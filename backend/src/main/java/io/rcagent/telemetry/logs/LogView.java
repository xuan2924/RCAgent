package io.rcagent.telemetry.logs;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 日志查询响应行：message 在读取时解析为 body、业务属性与协议字段，存储格式不变。 */
public record LogView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID eventId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant timestamp,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String instance,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String severity,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "原始存储文本") String message,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "可读正文；无法解析的普通文本只填此字段") String body,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "message 是否为可解析的 JSON 结构") boolean structured,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Field> attributes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Field> protocol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String traceId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String spanId) {
    public record Field(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String key,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String value,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "空值或协议噪声字段") boolean empty) {}

    public static LogView of(LogEntry entry, LogPayloadParser parser) {
        var parsed = parser.parse(entry.message());
        return new LogView(entry.eventId(), entry.timestamp(), entry.service(), entry.instance(), entry.severity(),
                entry.message(), parsed.body(), parsed.structured(), fields(parsed.attributes()), fields(parsed.protocol()),
                entry.traceId(), entry.spanId());
    }

    private static List<Field> fields(List<LogPayloadParser.Field> source) {
        return source.stream().map(f -> new Field(f.key(), f.value(), f.empty())).toList();
    }
}
