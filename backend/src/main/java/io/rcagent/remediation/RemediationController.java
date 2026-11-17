package io.rcagent.remediation;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api/tasks/{task}/remediations")
public class RemediationController {
    private final RemediationService service;

    public RemediationController(RemediationService service) {
        this.service = service;
    }

    @GetMapping("/catalog")
    public RemediationService.Catalog catalog(@PathVariable UUID task) {
        return service.catalog(task);
    }

    @GetMapping
    public List<RemediationService.Action> list(@PathVariable UUID task) {
        return service.list(task);
    }

    @PostMapping("/restore-mock")
    public RemediationService.Action confirm(
            @PathVariable UUID task,
            @RequestBody RemediationService.Confirmation input,
            Principal actor) {
        return service.confirm(task, input, actor.getName());
    }
}
