package io.rcagent.agent;

import io.rcagent.task.TaskService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api")
public class ApprovalController {
    public record Decision(
            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String fingerprint,
            @NotNull Boolean approve) {}

    private final ApprovalStore store;
    private final ToolPolicyService policy;
    private final TaskService tasks;

    public ApprovalController(ApprovalStore store, ToolPolicyService policy, TaskService tasks) {
        this.store = store;
        this.policy = policy;
        this.tasks = tasks;
    }

    @GetMapping("/configuration/tool-policy")
    public ToolPolicy policy() {
        return policy.settings();
    }

    @PutMapping("/configuration/tool-policy")
    public ToolPolicy configure(@RequestBody ToolPolicy settings) {
        return policy.update(settings);
    }

    @GetMapping("/tasks/{task}/approvals")
    public List<ApprovalStore.View> list(@PathVariable UUID task) {
        tasks.get(task);
        return store.list(task);
    }

    @PostMapping("/tasks/{task}/approvals/{approval}/decision")
    public ApprovalStore.View decide(
            @PathVariable UUID task,
            @PathVariable UUID approval,
            @Valid @RequestBody Decision decision,
            Principal administrator) {
        tasks.get(task);
        return store.decide(
                task,
                approval,
                decision.fingerprint(),
                decision.approve(),
                administrator.getName());
    }
}
