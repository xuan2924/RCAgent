package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.Set;

/** Small shared helpers for the bounded diagnostic runtime and its collaborators. */
final class AgentSupport {
    private static final Set<String> FATAL =
            Set.of("LEASE_LOST", "AGENT_INTERRUPTED", "AGENT_TOOL_DENIED", "AGENT_CONTEXT_LIMIT");

    private AgentSupport() {}

    static String encode(ObjectMapper json, Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw failure("AGENT_SERIALIZATION_FAILED");
        }
    }

    static boolean fatal(String code) {
        return FATAL.contains(code);
    }

    static BusinessException failure(String code) {
        return new BusinessException(
                code, "诊断未能在有效权限与资源限制内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }

    static BusinessException interrupted() {
        return new BusinessException("AGENT_INTERRUPTED", "诊断运行已被中断", HttpStatus.CONFLICT);
    }
}
