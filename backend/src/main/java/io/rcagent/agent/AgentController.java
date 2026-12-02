package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;

@RestController
@RequestMapping("/api")
public class AgentController {
    private final AgentConfigurationService configuration;
    private final TaskService tasks;
    private final AgentWorkspaceQueries queries;
    private final AgentEventStreams streams;
    private final ChildExecutions children;

    public AgentController(
            AgentConfigurationService configuration,
            TaskService tasks,
            AgentWorkspaceQueries queries,
            AgentEventStreams streams,
            ChildExecutions children) {
        this.configuration = configuration;
        this.tasks = tasks;
        this.queries = queries;
        this.streams = streams;
        this.children = children;
    }

    @GetMapping("/tasks/{id}/invocations")
    public AgentWorkspaceQueries.Invocations invocations(@PathVariable UUID id, @RequestParam UUID run) {
        tasks.get(id);
        return queries.invocations(id, run);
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
    public AgentWorkspaceQueries.ReportView report(@PathVariable UUID id) {
        tasks.get(id);
        return queries.report(id);
    }

    @GetMapping("/tasks/{id}/evidence")
    public List<AgentWorkspaceQueries.Evidence> evidence(@PathVariable UUID id, @RequestParam UUID run) {
        tasks.get(id);
        return queries.evidence(id, run);
    }

    @GetMapping("/tasks/{id}/events")
    public List<AgentWorkspaceQueries.Event> events(
            @PathVariable UUID id, @RequestParam(defaultValue = "0") long after) {
        tasks.get(id);
        validateCursor(after);
        return queries.events(id, after);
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

    private static void validateCursor(long cursor) {
        if (cursor < 0)
            throw new BusinessException("INVALID_EVENT_CURSOR", "事件游标无效", HttpStatus.BAD_REQUEST);
    }
}
