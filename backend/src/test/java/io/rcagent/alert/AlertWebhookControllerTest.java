package io.rcagent.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;

import io.rcagent.common.ApiErrors;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Routing and error mapping only; authentication is covered by AlertSecurityTest. */
@WebMvcTest(controllers = AlertWebhookController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({ApiErrors.class, AlertWebhookControllerTest.Adapters.class})
class AlertWebhookControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean AlertIngestion ingestion;

    /** 刻意不加 @TestConfiguration/@Configuration：否则 RcAgentApplication 的组件扫描会在 ApplicationWiringTest 中把它扫进生产上下文，造成 alertmanager 适配器重复。 */
    static class Adapters {
        @Bean
        AlertSourceAdapter alertmanagerStub() {
            return stub("alertmanager", "from-alertmanager");
        }

        @Bean
        AlertSourceAdapter otherStub() {
            return stub("other", "from-other");
        }

        private static AlertSourceAdapter stub(String type, String version) {
            return new AlertSourceAdapter() {
                public String type() {
                    return type;
                }

                public AlertWebhook parse(JsonNode body) {
                    return new AlertWebhook(version, null, null, null, null, null, java.util.List.of());
                }
            };
        }
    }

    @Test
    void unknownSourceIs404AndNeverIngested() throws Exception {
        mvc.perform(post("/api/alerts/webhook/nope").contentType("application/json").content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ALERT_SOURCE_UNKNOWN"));
        verifyNoInteractions(ingestion);
    }

    @Test
    void knownSourceReachesIngestionWithItsParsedWebhook() throws Exception {
        mvc.perform(post("/api/alerts/webhook/other").contentType("application/json").content("{}"))
                .andExpect(status().isAccepted());
        var captor = ArgumentCaptor.forClass(AlertWebhook.class);
        verify(ingestion).accept(eq("other"), captor.capture());
        assertThat(captor.getValue().version()).isEqualTo("from-other");
    }

    @Test
    void barePathStillRoutesToAlertmanager() throws Exception {
        mvc.perform(post("/api/alerts/webhook").contentType("application/json").content("{}"))
                .andExpect(status().isAccepted());
        var captor = ArgumentCaptor.forClass(AlertWebhook.class);
        verify(ingestion).accept(eq("alertmanager"), captor.capture());
        assertThat(captor.getValue().version()).isEqualTo("from-alertmanager");
    }
}
