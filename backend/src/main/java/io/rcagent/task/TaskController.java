package io.rcagent.task;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api/tasks")
public class TaskController {
    private final TaskService service;
    private final io.rcagent.telemetry.DiagnosticRateLimit limits;

    public TaskController(TaskService service, io.rcagent.telemetry.DiagnosticRateLimit limits) {
        this.service = service;
        this.limits = limits;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskView create(@Valid @RequestBody TaskRequest request, Principal principal) {
        limits.admit(principal.getName());
        return service.create(request, principal.getName());
    }

    @GetMapping
    public List<TaskView> list(
            @RequestParam(required = false) UUID before,
            @RequestParam(defaultValue = "20") int limit) {
        return service.list(before, limit);
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id) {
        service.cancel(id);
    }

    @GetMapping("/{id}")
    public TaskView get(@PathVariable UUID id) {
        return service.get(id);
    }
}
