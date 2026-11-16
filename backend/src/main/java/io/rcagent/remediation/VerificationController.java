package io.rcagent.remediation;

import io.rcagent.task.TaskService;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tasks/{task}/verifications")
public class VerificationController {
    public record View(UUID actionId, UUID sourceEpoch, long revision, Instant start, Instant end, Instant evaluateAfter,
                       String criteria, String state, String verdict, String reason, String observations, Instant checkedAt) {}
    private final VerificationMapper mapper;
    private final TaskService tasks;
    public VerificationController(VerificationMapper mapper,TaskService tasks) { this.mapper=mapper; this.tasks=tasks; }
    @GetMapping public List<View> list(@PathVariable UUID task) {
        tasks.get(task);
        return mapper.list(task).stream().map(row -> new View(row.actionId(),row.sourceEpoch(),row.revision(),row.windowStart(),row.windowEnd(),
            row.evaluateAfter(),row.criteria(),row.state(),row.verdict(),row.reason(),row.observations(),row.checkedAt())).toList();
    }
}
