package io.rcagent.agent.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;

import io.rcagent.common.BusinessException;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;

import org.springframework.http.HttpStatus;

import java.util.Set;

/**
 * Typed, validated tool arguments. LangChain4j owns the wire schema; Jakarta Validation owns
 * structural bounds, so adapters no longer re-implement per-field parsing. Unknown fields and
 * scalar coercion are rejected, matching the closed additionalProperties=false schemas.
 */
public final class ToolArguments {
    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();
    private static final ObjectMapper MAPPER = mapper();
    private static final ObjectMapper LENIENT_MAPPER =
            mapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private ToolArguments() {}

    private static ObjectMapper mapper() {
        var mapper =
                new ObjectMapper()
                        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                        .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
                        .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, true);
        mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        return mapper;
    }

    public interface Serviced {
        String service();
    }

    public interface Windowed {
        String start();

        String end();
    }

    public record QueryLogs(
            @Size(max = 128) String service,
            @Size(max = 256) String keyword,
            @Size(max = 16) String severity,
            @Size(max = 64) String traceId,
            @Size(max = 128) String instance,
            @Size(max = 64) String start,
            @Size(max = 64) String end,
            @Min(0) @Max(10000) Integer offset)
            implements Serviced, Windowed {}

    public record LogPatterns(
            @Size(max = 128) String service,
            @Size(max = 16) String severity,
            @Size(max = 128) String instance,
            @Size(max = 64) String traceId,
            @Size(max = 256) String keyword,
            @Size(max = 64) String start,
            @Size(max = 64) String end)
            implements Serviced, Windowed {}

    public record Metrics(
            @Size(max = 128) String service,
            @NotBlank @Size(max = 256) String name,
            @NotBlank @Pattern(regexp = "GAUGE|COUNTER") String kind,
            @Size(max = 128) String instance,
            @Size(max = 128) String labelKey,
            @Size(max = 256) String labelValue,
            @Size(max = 64) String start,
            @Size(max = 64) String end,
            @Pattern(regexp = "RAW|AVG|MIN|MAX|LAST") String aggregation,
            @Min(1) @Max(3600) Integer bucketSeconds)
            implements Serviced, Windowed {}

    public record ListMetrics(@Size(max = 128) String service) implements Serviced {}

    public record SearchTraces(
            @Size(max = 128) String service,
            @Size(max = 64) String start,
            @Size(max = 64) String end,
            @Size(max = 200) String keyword,
            @Pattern(regexp = "OK|ERROR|UNSET") String status,
            @Min(0) @Max(86400000) Integer minDurationMs)
            implements Serviced, Windowed {}

    public record GetTrace(
            @NotBlank @Pattern(regexp = "(?!0{32}$)[0-9a-f]{32}") String traceId,
            @Size(max = 64) String start,
            @Size(max = 64) String end)
            implements Windowed {}

    public record Topology(
            @Size(max = 128) String service,
            @Size(max = 64) String start,
            @Size(max = 64) String end)
            implements Serviced, Windowed {}

    public record ChangeEvents(
            @Size(max = 128) String service,
            @Size(max = 64) String changeType,
            @Size(max = 64) String start,
            @Size(max = 64) String end,
            @Min(1) @Max(50) Integer limit)
            implements Serviced, Windowed {}

    public record Knowledge(
            @NotBlank @Size(max = 2000) String query, @Min(1) @Max(5) Integer limit) {}

    public record Attachment(
            @NotBlank @Size(max = 255) String filename,
            @Min(0) Integer offset,
            @Min(1) Integer limit) {}

    public record ListAttachments() {}

    public record ReadEvidence(
            @Pattern(regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
                    String evidenceId,
            @Min(0) Integer offset,
            @Min(1) Integer limit) {}

    /** Guardrail-only view: optional policy fields, ignoring tool-specific required arguments. */
    public record GuardrailArgs(
            @Size(max = 64) String start,
            @Size(max = 64) String end,
            @Min(0) Integer offset,
            @Size(max = 16) String severity) {}

    public static Class<?> argumentType(String tool) {
        return switch (tool) {
            case "query_logs" -> QueryLogs.class;
            case "aggregate_log_patterns" -> LogPatterns.class;
            case "query_metrics", "compare_metric_baseline", "query_histogram_quantiles" -> Metrics.class;
            case "list_metrics" -> ListMetrics.class;
            case "search_traces" -> SearchTraces.class;
            case "get_trace" -> GetTrace.class;
            case "query_topology" -> Topology.class;
            case "query_change_events" -> ChangeEvents.class;
            case "search_knowledge" -> Knowledge.class;
            case "read_attachment" -> Attachment.class;
            case "list_attachments" -> ListAttachments.class;
            case "read_evidence" -> ReadEvidence.class;
            default -> throw invalid();
        };
    }

    public static Object bind(String tool, String arguments) {
        return bind(tool, arguments, argumentType(tool));
    }

    public static <T> T bind(String tool, String arguments, Class<T> type) {
        if (arguments == null) throw invalid();
        try {
            T value = MAPPER.readValue(arguments, type);
            if (value == null) throw invalid();
            Set<ConstraintViolation<T>> violations = VALIDATOR.validate(value);
            if (!violations.isEmpty()) throw invalid();
            return value;
        } catch (JsonProcessingException e) {
            throw invalid();
        }
    }

    /** Lenient shape binding for the stateless guardrail; required tool fields stay with adapters. */
    public static GuardrailArgs bindGuardrail(String arguments) {
        if (arguments == null) throw invalid();
        try {
            GuardrailArgs value = LENIENT_MAPPER.readValue(arguments, GuardrailArgs.class);
            if (value == null) throw invalid();
            if (!VALIDATOR.validate(value).isEmpty()) throw invalid();
            return value;
        } catch (JsonProcessingException e) {
            throw invalid();
        }
    }

    public static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    static BusinessException invalid() {
        return new BusinessException("AGENT_TOOL_INVALID", "工具参数无效", HttpStatus.BAD_REQUEST);
    }
}
