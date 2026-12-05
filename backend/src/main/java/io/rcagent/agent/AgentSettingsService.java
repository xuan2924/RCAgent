package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.store.AgentSettingsMapper;
import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class AgentSettingsService {
    private final AgentSettingsMapper mapper;
    private final ObjectMapper json;
    private final ModelProperties secrets;

    @Schema(name = "AgentSettingsView")
    public record View(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AgentSettings settings,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean keyConfigured) {}

    public AgentSettingsService(
            AgentSettingsMapper mapper, ObjectMapper json, ModelProperties secrets) {
        this.mapper = mapper;
        this.json = json;
        this.secrets = secrets;
    }

    public AgentSettings settings() {
        return mapper.configuration()
                .map(
                        content -> {
                            try {
                                return json.readValue(content, AgentSettings.class);
                            } catch (JsonProcessingException e) {
                                throw new BusinessException(
                                        "AGENT_CONFIG_INVALID",
                                        "持久化模型配置无效",
                                        HttpStatus.INTERNAL_SERVER_ERROR);
                            }
                        })
                .orElseGet(AgentSettings::defaults);
    }

    public View view() {
        return new View(settings(), secrets.apiKey() != null && !secrets.apiKey().isBlank());
    }

    public View update(AgentSettings settings) {
        try {
            mapper.configure(json.writeValueAsString(settings));
        } catch (JsonProcessingException e) {
            throw new BusinessException("AGENT_CONFIG_INVALID", "模型配置无效", HttpStatus.BAD_REQUEST);
        }
        return view();
    }
}
