package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Read-only projection of the append-only verdict history; one bad row never hides the others. */
@Service
public class RecoveryVerificationService {
    private final RemediationRequestStore requests;
    private final RecoveryVerificationStore store;
    private final ObjectMapper json;

    public RecoveryVerificationService(
            RemediationRequestStore requests,
            RecoveryVerificationStore store,
            ObjectMapper json) {
        this.requests = requests;
        this.store = store;
        this.json = json;
    }

    public List<RecoveryVerificationView> list(UUID task, UUID request) {
        requests
                .find(task, request)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "REMEDIATION_REQUEST_NOT_FOUND",
                                        "处突申请不存在",
                                        HttpStatus.NOT_FOUND));
        return store.history(task, request).stream().map(this::view).toList();
    }

    private RecoveryVerificationView view(RecoveryVerificationMapper.Row row) {
        return new RecoveryVerificationView(
                row.requestId(),
                row.version(),
                row.taskId(),
                row.ruleKey(),
                row.windowStart(),
                row.windowEnd(),
                row.verdict(),
                row.reason(),
                observations(row.observations()),
                row.checkedAt(),
                row.terminal());
    }

    private JsonNode observations(String text) {
        if (text == null) return json.createObjectNode().put("failure", "UNREADABLE_OBSERVATIONS");
        try {
            JsonNode decoded = json.readTree(text);
            return decoded == null
                    ? json.createObjectNode().put("failure", "UNREADABLE_OBSERVATIONS")
                    : decoded;
        } catch (JsonProcessingException unreadable) {
            return json.createObjectNode().put("failure", "UNREADABLE_OBSERVATIONS");
        }
    }
}
