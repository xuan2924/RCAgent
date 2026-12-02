package io.rcagent.agent;

import io.rcagent.task.TaskService;

import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/tasks/{task}/recovery")
public class RecoveryController {
    private final TaskService tasks;
    private final TaskRecoveryService recovery;

    public RecoveryController(TaskService tasks, TaskRecoveryService recovery) {
        this.tasks = tasks;
        this.recovery = recovery;
    }

    @GetMapping
    public TaskRecoveryService.View view(@PathVariable UUID task) {
        tasks.get(task);
        return recovery.view(task);
    }
}
