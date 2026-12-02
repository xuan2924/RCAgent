package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read-side application service for task workspaces; controllers stay free of mapper row types. */
@Service
public class AgentWorkspaceQueries {
    public record Event(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String id,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) UUID runId,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String type,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String summary,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) Instant createdAt,
            UUID invocationId) {
        static Event of(AgentEventMapper.Event value) {
            return new Event(
                    Long.toString(value.id()),
                    value.runId(),
                    value.type(),
                    value.summary(),
                    value.createdAt(),
                    value.invocationId());
        }
    }

    public record Evidence(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) UUID id,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) UUID runId,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String source,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String content,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) boolean hasObservations,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) Instant createdAt,
            UUID invocationId,
            JsonNode scope) {}

    public record ReportView(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED, allowableValues = {"PUBLISHED", "NOT_PUBLISHED"}) String state,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED, nullable = true) UUID runId,
            @io.swagger.v3.oas.annotations.media.Schema(nullable = true) DiagnosticReport report) {}

    public record Row(
            UUID invocationId,
            UUID taskId,
            UUID runId,
            String actorRole,
            UUID childId,
            int roundNo,
            String mode,
            String state,
            String model,
            Integer inputTokens,
            Integer outputTokens,
            Integer totalTokens,
            String finishReason,
            Long latencyMs,
            Instant startedAt,
            Instant finishedAt) {}

    public record Invocations(List<Row> rows, long knownUsage, int total) {}

    private final AgentEventMapper eventMapper;
    private final AgentReportMapper reportMapper;
    private final AgentEvidenceMapper evidenceMapper;
    private final InvocationLedger ledger;
    private final ObjectMapper json;

    public AgentWorkspaceQueries(
            AgentEventMapper eventMapper,
            AgentReportMapper reportMapper,
            AgentEvidenceMapper evidenceMapper,
            InvocationLedger ledger,
            ObjectMapper json) {
        this.eventMapper = eventMapper;
        this.reportMapper = reportMapper;
        this.evidenceMapper = evidenceMapper;
        this.ledger = ledger;
        this.json = json;
    }

    public Invocations invocations(UUID task, UUID run) {
        var rows = ledger.list(task, run).stream().map(AgentWorkspaceQueries::row).toList();
        return new Invocations(
                rows,
                rows.stream().filter(row -> row.state().equals("COMPLETED")).count(),
                rows.size());
    }

    public ReportView report(UUID task) {
        return reportMapper.finalReport(task)
                .map(
                        value -> {
                            try {
                                return new ReportView(
                                        "PUBLISHED",
                                        value.runId(),
                                        json.readValue(value.content(), DiagnosticReport.class));
                            } catch (JsonProcessingException e) {
                                throw new BusinessException(
                                        "REPORT_READ_FAILED",
                                        "报告无法读取",
                                        HttpStatus.INTERNAL_SERVER_ERROR);
                            }
                        })
                .orElseGet(() -> new ReportView("NOT_PUBLISHED", null, null));
    }

    public List<Evidence> evidence(UUID task, UUID run) {
        return evidenceMapper.evidenceList(task, run).stream()
                .map(
                        value ->
                                new Evidence(
                                        value.id(),
                                        value.runId(),
                                        value.source(),
                                        value.content(),
                                        value.hasObservations(),
                                        value.createdAt(),
                                        value.invocationId(),
                                        scope(value.scopeJson())))
                .toList();
    }

    public List<Event> events(UUID task, long after) {
        return eventMapper.eventsById(task, after).stream().map(Event::of).toList();
    }

    private static Row row(InvocationLedger.Row value) {
        return new Row(
                value.invocationId(),
                value.taskId(),
                value.runId(),
                value.actorRole(),
                value.childId(),
                value.roundNo(),
                value.mode(),
                value.state(),
                value.model(),
                value.inputTokens(),
                value.outputTokens(),
                value.totalTokens(),
                value.finishReason(),
                value.latencyMs(),
                value.startedAt(),
                value.finishedAt());
    }

    private JsonNode scope(String raw) {
        try {
            return raw == null ? null : json.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid stored evidence scope", e);
        }
    }
}
