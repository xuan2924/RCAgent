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

    public TaskController(TaskService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskCreatedView create(@Valid @RequestBody TaskRequest request, Principal principal) {
        return TaskCreatedView.of(service.createResolved(request, principal.getName()));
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
