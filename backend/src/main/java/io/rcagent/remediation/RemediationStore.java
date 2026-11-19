package io.rcagent.remediation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class RemediationStore {
    public record Prepared(RemediationMapper.Row row, boolean execute) {}

    private final RemediationMapper mapper;
    private final ObjectMapper json;

    public RemediationStore(RemediationMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public Optional<RemediationMapper.Row> find(UUID task, UUID id) {
        return mapper.find(task, id);
    }

    public List<RemediationMapper.Row> list(UUID task) {
        return mapper.list(task);
    }

    @Transactional
    public Prepared prepare(UUID task, RemediationService.Confirmation input, String actor) {
        boolean inserted = mapper.insert(task, input, actor) == 1;
        var row =
                mapper.find(task, input.requestId())
                        .orElseThrow(() -> RemediationService.error("REMEDIATION_CONFLICT"));
        matches(row, input);
        return new Prepared(row, inserted);
    }

    @Transactional
    public RemediationMapper.Row finish(UUID task, UUID id, MockControl.Result result) {
        String receipt = null;
        try {
            if (result.receipt() != null) receipt = json.writeValueAsString(result.receipt());
        } catch (JsonProcessingException e) {
            result = new MockControl.Result("UNCERTAIN", null);
        }
        mapper.finish(
                task,
                id,
                result.state(),
                receipt,
                "APPLIED".equals(result.state()) ? null : "MOCK_" + result.state());
        return mapper.find(task, id)
                .orElseThrow(() -> RemediationService.error("REMEDIATION_NOT_FOUND"));
    }

    static void matches(RemediationMapper.Row row, RemediationService.Confirmation input) {
        if (!row.runId().equals(input.runId())
                || !row.action().equals(input.resolvedAction())
                || !row.sourceEpoch().equals(input.sourceEpoch())
                || row.expectedRevision() != input.expectedRevision())
            throw RemediationService.error("REMEDIATION_ID_REUSED");
    }
}
