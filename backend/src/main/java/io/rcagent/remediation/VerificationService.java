package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read-side verification views; the controller never sees the persistence row. */
@Service
public class VerificationService {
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
    private final ObjectMapper json;

    public VerificationService(VerificationMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public List<View> list(UUID task) {
        return mapper.list(task).stream().map(this::view).toList();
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
