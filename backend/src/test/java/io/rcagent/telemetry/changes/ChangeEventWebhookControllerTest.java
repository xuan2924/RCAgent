package io.rcagent.telemetry.changes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.common.ApiErrors;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ChangeEventWebhookControllerTest {
    private final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();

    { validator.afterPropertiesSet(); }

    @AfterEach void close() { validator.close(); }

    @Test void validChangeEventsAreAcceptedAndInvalidOnesAreRejectedBeforeTheService() throws Exception {
        var service = mock(ChangeEventService.class);
        var id = UUID.randomUUID();
        when(service.record(any())).thenReturn(id);
        var mvc = MockMvcBuilders.standaloneSetup(new ChangeEventWebhookController(service))
                .setControllerAdvice(new ApiErrors()).setValidator(validator).build();
        mvc.perform(post("/api/changes/webhook").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"orders\",\"changeType\":\"DEPLOY\",\"title\":\"deploy\",\"source\":\"ci\",\"occurredAt\":\"2026-01-01T00:00:00Z\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(id.toString()));
        mvc.perform(post("/api/changes/webhook").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"orders\",\"changeType\":\"DEPLOY\",\"source\":\"ci\",\"occurredAt\":\"2026-01-01T00:00:00Z\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
