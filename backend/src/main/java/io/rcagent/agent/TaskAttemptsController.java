package io.rcagent.agent;

import io.rcagent.task.TaskService;

import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/tasks/{task}/attempts")
public class TaskAttemptsController {
    private final TaskService tasks;
    private final TaskAttemptsService attempts;

    public TaskAttemptsController(TaskService tasks, TaskAttemptsService attempts) {
        this.tasks = tasks;
        this.attempts = attempts;
    }

    @GetMapping
    public TaskAttemptsService.View view(@PathVariable UUID task) {
        tasks.get(task);
        return attempts.view(task);
    }
}
