package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.task.TaskService;

import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/api/tasks/{task}/verifications")
public class VerificationController {
    public record View(
            UUID actionId,
            UUID sourceEpoch,
            long revision,
            Instant start,
            Instant end,
            Instant evaluateAfter,
            String criteria,
            String state,
            String verdict,
            String reason,
            String observations,
            Instant checkedAt,
            List<CriterionResult> criterionResults) {}

    private final VerificationMapper mapper;
    private final TaskService tasks;
    private final VerificationWorker worker;
    private final ObjectMapper json;

    public VerificationController(
            VerificationMapper mapper,
            TaskService tasks,
            VerificationWorker worker,
            ObjectMapper json) {
        this.mapper = mapper;
        this.tasks = tasks;
        this.worker = worker;
        this.json = json;
    }

    @GetMapping
    public List<View> list(@PathVariable UUID task) {
        tasks.get(task);
        return mapper.list(task).stream().map(this::view).toList();
    }

    @PostMapping("/{action}/recheck")
    public List<View> recheck(@PathVariable UUID task, @PathVariable UUID action) {
        tasks.get(task);
        worker.recheck(task, action);
        return list(task);
    }

    private View view(VerificationMapper.Row row) {
        List<CriterionResult> results = List.of();
        if (row.observations() != null) {
            try {
                var node = json.readTree(row.observations()).get("criteria");
                if (node != null) {
                    results =
                            json.convertValue(node, new TypeReference<List<CriterionResult>>() {});
                }
            } catch (JsonProcessingException invalid) {
                throw RemediationService.error("VERIFICATION_ARCHIVE_INVALID");
            }
        }
        return new View(
                row.actionId(),
                row.sourceEpoch(),
                row.revision(),
                row.windowStart(),
                row.windowEnd(),
                row.evaluateAfter(),
                row.criteria(),
                row.state(),
                row.verdict(),
                row.reason(),
                row.observations(),
                row.checkedAt(),
                results);
    }
}
