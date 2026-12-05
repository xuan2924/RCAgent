package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.logs.LogPayloadParser;
import io.rcagent.telemetry.logs.LogView;
import io.rcagent.telemetry.metrics.MetricQueries;
import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** /api/correlation response: log rows are LogView (body and attributes parsed on the backend), never raw storage entries. */
@Schema(name = "CorrelationResult")
public record CorrelationView(
        @Schema(requiredMode = REQUIRED) LinkedLogs linkedLogs,
        @Schema(requiredMode = REQUIRED) List<ContextLog> timeContext,
        @Schema(requiredMode = REQUIRED, allowableValues = {"NO_DATA", "READY"}) String timeContextState,
        @Schema(requiredMode = REQUIRED) boolean contextTruncated,
        @Schema(requiredMode = REQUIRED) LinkedMetrics metrics,
        @Schema(requiredMode = REQUIRED) Instant start,
        @Schema(requiredMode = REQUIRED) Instant end,
        @Schema(requiredMode = REQUIRED) String source,
        @Schema(requiredMode = REQUIRED, allowableValues = {"INDEPENDENT_QUERIES"}) String consistency) {

    @Schema(name = "CorrelationLinkedLogs")
    public record LinkedLogs(
            @Schema(requiredMode = REQUIRED, allowableValues = {"TRACE_ID"}) String method,
            @Schema(requiredMode = REQUIRED, allowableValues = {"NOT_REQUESTED", "NO_DATA", "READY"}) String state,
            @Schema(description = "仅在提供 traceId 时出现；未请求时省略") @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) LogPage page) {}

    @Schema(name = "CorrelationLogPage")
    public record LogPage(
            @Schema(requiredMode = REQUIRED) List<LogView> rows,
            @Schema(requiredMode = REQUIRED) boolean hasMore,
            @Schema(requiredMode = REQUIRED, nullable = true) Integer nextOffset,
            @Schema(requiredMode = REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state) {}

    @Schema(name = "CorrelationContextLog")
    public record ContextLog(
            @Schema(requiredMode = REQUIRED) LogView entry,
            @Schema(requiredMode = REQUIRED, allowableValues = {"UNLINKED", "INVALID_TRACE_ID", "TRACE_ID", "OTHER_TRACE", "HAS_TRACE_ID"}) String relation) {}

    @Schema(name = "CorrelationMetrics")
    public record LinkedMetrics(
            @Schema(requiredMode = REQUIRED, allowableValues = {"SERVICE_INSTANCE_TIME"}) String method,
            @Schema(requiredMode = REQUIRED, allowableValues = {"NOT_REQUESTED", "NO_DATA", "READY"}) String state,
            @Schema(description = "仅在提供 metricName 时出现；未请求时省略") @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) MetricQueries.Result result) {}

    static CorrelationView of(SignalCorrelation.Result result, LogPayloadParser parser) {
        var linked = result.linkedLogs();
        var page = linked.page() == null ? null : new LogPage(
                linked.page().rows().stream().map(entry -> LogView.of(entry, parser)).toList(),
                linked.page().hasMore(), linked.page().nextOffset(), linked.page().state());
        var context = result.timeContext().stream()
                .map(log -> new ContextLog(LogView.of(log.entry(), parser), log.relation())).toList();
        var metrics = result.metrics();
        return new CorrelationView(new LinkedLogs(linked.method(), linked.state(), page), context, result.timeContextState(),
                result.contextTruncated(), new LinkedMetrics(metrics.method(), metrics.state(), metrics.result()),
                result.start(), result.end(), result.source(), result.consistency());
    }
}
