package io.rcagent.remediation;

import io.rcagent.task.TaskService;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/tasks/{task}/verifications")
public class VerificationController {
    private final VerificationService verifications;
    private final TaskService tasks;
    private final VerificationWorker worker;

    public VerificationController(
            VerificationService verifications, TaskService tasks, VerificationWorker worker) {
        this.verifications = verifications;
        this.tasks = tasks;
        this.worker = worker;
    }

    @GetMapping
    public List<VerificationService.View> list(@PathVariable UUID task) {
        tasks.get(task);
        return verifications.list(task);
    }

    @PostMapping("/{action}/recheck")
    public List<VerificationService.View> recheck(
            @PathVariable UUID task, @PathVariable UUID action) {
        tasks.get(task);
        worker.recheck(task, action);
        return verifications.list(task);
    }
}
