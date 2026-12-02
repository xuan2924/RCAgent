package io.rcagent.agent;

import io.rcagent.task.TaskService;

import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/tasks/{task}/recovery")
public class RecoveryController {
    private final TaskService tasks;
    private final RecoveryService recovery;

    public RecoveryController(TaskService tasks, RecoveryService recovery) {
        this.tasks = tasks;
        this.recovery = recovery;
    }

    @GetMapping
    public RecoveryService.View view(@PathVariable UUID task) {
        tasks.get(task);
        return recovery.view(task);
    }
}
