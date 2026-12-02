package io.rcagent.remediation;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

/** OPERATOR requests an action; a different APPROVER decides and the dispatcher runs once. */
@RestController
@RequestMapping("/api/tasks/{task}/remediation-requests")
public class RemediationApprovalController {
    private final RemediationApprovalService service;

    public RemediationApprovalController(RemediationApprovalService service) {
        this.service = service;
    }

    @GetMapping("/catalog")
    public RemediationCatalog catalog(@PathVariable UUID task) {
        return service.catalog(task);
    }

    @GetMapping
    public List<RemediationRequestView> list(@PathVariable UUID task) {
        return service.list(task);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RemediationRequestView create(
            @PathVariable UUID task,
            @RequestBody RemediationCreateCommand input,
            Principal actor) {
        return service.create(task, input, actor.getName());
    }

    @PostMapping("/{id}/decision")
    public RemediationRequestView decide(
            @PathVariable UUID task,
            @PathVariable UUID id,
            @RequestBody RemediationDecision input,
            Principal actor) {
        return service.decide(task, id, input, actor.getName());
    }

    @PostMapping("/{id}/dispatch")
    public RemediationRequestView dispatch(@PathVariable UUID task, @PathVariable UUID id) {
        return service.dispatch(task, id);
    }
}
