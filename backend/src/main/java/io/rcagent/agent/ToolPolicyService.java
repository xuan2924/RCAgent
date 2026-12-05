package io.rcagent.agent;

import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.agent.store.ToolPolicyMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ToolPolicyService {
    private final ToolPolicyMapper mapper;
    private final ObjectMapper json;

    public ToolPolicyService(ToolPolicyMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public ToolPolicy settings() {
        return mapper.policy()
                .map(
                        content -> {
                            try {
                                return json.readValue(content, ToolPolicy.class);
                            } catch (JsonProcessingException e) {
                                throw invalid();
                            }
                        })
                .orElseGet(ToolPolicy::defaults);
    }

    public ToolPolicy update(ToolPolicy policy) {
        try {
            mapper.policyUpdate(json.writeValueAsString(policy));
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        return policy;
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "TOOL_POLICY_INVALID", "工具策略无法处理", HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
