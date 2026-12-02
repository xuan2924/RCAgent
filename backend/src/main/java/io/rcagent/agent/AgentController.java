package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api")
public class AgentController {
    public record Event(
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String id,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) UUID runId,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String type,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) String summary,
            @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED) Instant createdAt,
            UUID invocationId) {}

    public record Evidence(
            UUID id,
            UUID runId,
            String source,
            String content,
            boolean hasObservations,
            Instant createdAt,UUID invocationId,com.fasterxml.jackson.databind.JsonNode scope) {}

    public record ReportView(String state, UUID runId, DiagnosticReport report) {}

    private final AgentConfigurationService configuration;
    private final TaskService tasks;
    private final AgentMapper mapper;
    private final ObjectMapper json;
    private final AgentEventStreams streams;
    private final ChildExecutions children;
    private final InvocationLedger ledger;

    public AgentController(
            AgentConfigurationService configuration,
            TaskService tasks,
            AgentMapper mapper,
            ObjectMapper json,
            AgentEventStreams streams,
            ChildExecutions children,InvocationLedger ledger) {
        this.ledger=ledger;
        this.configuration = configuration;
        this.tasks = tasks;
        this.mapper = mapper;
        this.json = json;
        this.streams = streams;
        this.children = children;
    }

    public record Invocations(List<InvocationLedger.Row> rows,long knownUsage,int total) {}
    @GetMapping("/tasks/{id}/invocations")
    public Invocations invocations(@PathVariable UUID id,@RequestParam UUID run) {
        tasks.get(id); var rows=ledger.list(id,run);
        return new Invocations(rows,rows.stream().filter(row -> row.state().equals("COMPLETED")).count(),rows.size());
    }
    private com.fasterxml.jackson.databind.JsonNode scope(String raw) {
        try { return raw==null ? null : json.readTree(raw); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Invalid stored evidence scope",e); }
    }
    @GetMapping("/tasks/{id}/children")
    public List<ChildExecutions.View> children(@PathVariable UUID id) {
        tasks.get(id);
        return children.list(id);
    }

    @GetMapping("/configuration/agent")
    public AgentConfigurationService.View configuration() {
        return configuration.view();
    }

    @PutMapping("/configuration/agent")
    public AgentConfigurationService.View configure(@RequestBody AgentSettings settings) {
        return configuration.update(settings);
    }

    @GetMapping("/tasks/{id}/report")
    public ReportView report(@PathVariable UUID id) {
        tasks.get(id);
        return mapper.finalReport(id)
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

    @GetMapping("/tasks/{id}/evidence")
    public List<Evidence> evidence(@PathVariable UUID id, @RequestParam UUID run) {
        tasks.get(id);
        return mapper.evidenceList(id, run).stream()
                .map(
                        value ->
                                new Evidence(
                                        value.id(),
                                        value.runId(),
                                        value.source(),
                                        value.content(),
                                        value.hasObservations(),
                                        value.createdAt(),value.invocationId(),scope(value.scopeJson())))
                .toList();
    }

    @GetMapping("/tasks/{id}/events")
    public List<Event> events(@PathVariable UUID id, @RequestParam(defaultValue = "0") long after) {
        tasks.get(id);
        validateCursor(after);
        return mapper.eventsById(id, after).stream().map(AgentController::event).toList();
    }

    @GetMapping(value = "/tasks/{id}/stream", produces = "text/event-stream")
    public SseEmitter stream(
            @PathVariable UUID id,
            @RequestHeader(value = "Last-Event-ID", required = false) Long last,
            @RequestParam(defaultValue = "0") long after) {
        tasks.get(id);
        long cursor = last == null ? after : last;
        validateCursor(cursor);
        return streams.open(id, cursor);
    }

    static Event event(AgentMapper.Event value) {
        return new Event(
                Long.toString(value.id()),
                value.runId(),
                value.type(),
                value.summary(),
                value.createdAt(), value.invocationId());
    }

    private static void validateCursor(long cursor) {
        if (cursor < 0)
            throw new BusinessException("INVALID_EVENT_CURSOR", "事件游标无效", HttpStatus.BAD_REQUEST);
    }
}
