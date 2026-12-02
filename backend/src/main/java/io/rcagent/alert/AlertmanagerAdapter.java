package io.rcagent.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Standard Alertmanager webhook v4. Unknown upstream fields (externalURL, generatorURL, ...) are ignored. */
@Component
public class AlertmanagerAdapter implements AlertSourceAdapter {
    private final ObjectMapper json;

    public AlertmanagerAdapter(ObjectMapper json) {
        this.json = json.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public String type() {
        return "alertmanager";
    }

    public AlertWebhook parse(JsonNode body) {
        try {
            return json.treeToValue(body, AlertWebhook.class);
        } catch (JsonProcessingException | IllegalArgumentException failure) {
            throw new BusinessException("INVALID_ALERT_WEBHOOK", "告警通知格式、分组、时间或大小无效", HttpStatus.BAD_REQUEST);
        }
    }
}
