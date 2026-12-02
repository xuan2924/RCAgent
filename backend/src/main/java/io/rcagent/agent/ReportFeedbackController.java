package io.rcagent.agent;

import io.rcagent.task.TaskService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

/**
 * Human accuracy feedback on the task's published report.
 *
 * <p>Reads follow the global GET=VIEWER rule and writes follow the repository-wide POST=OPERATOR
 * rule in {@link io.rcagent.auth.SecurityConfig}, matching other task-scoped writes. The submitter
 * is always the authenticated principal; the request body cannot choose it.
 */
@RestController
@RequestMapping("/api/tasks/{task}/report/feedback")
public class ReportFeedbackController {
    public record ReportFeedbackRequest(
            @NotNull Boolean accurate,
            @Size(max = 4000) String actualRootCause,
            @Size(max = 4000) String note) {}

    private final ReportFeedbackService feedback;
    private final TaskService tasks;

    public ReportFeedbackController(ReportFeedbackService feedback, TaskService tasks) {
        this.feedback = feedback;
        this.tasks = tasks;
    }

    @GetMapping
    public List<ReportFeedbackService.ReportFeedbackView> list(@PathVariable UUID task) {
        tasks.get(task);
        return feedback.list(task);
    }

    @PostMapping
    public ReportFeedbackService.ReportFeedbackView submit(
            @PathVariable UUID task,
            @Valid @RequestBody ReportFeedbackRequest request,
            Principal principal) {
        tasks.get(task);
        return feedback.submit(
                task,
                principal.getName(),
                request.accurate(),
                request.actualRootCause(),
                request.note());
    }
}
