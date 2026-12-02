package io.rcagent.knowledge;

import io.rcagent.auth.SecurityConfig;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers=EmbeddingController.class, properties={"rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
    "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class EmbeddingControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean EmbeddingConfigurationService configuration;
    @Test void configurationRequiresSessionCsrfAndUsesAuthenticatedActor() throws Exception {
        mvc.perform(get("/api/knowledge/embedding")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/knowledge/embedding").with(user("admin").roles("ADMIN"))
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true}")).andExpect(status().isForbidden());
        verifyNoInteractions(configuration);
        mvc.perform(put("/api/knowledge/embedding").with(user("real-admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"enabled\":true,\"model\":\"embedding\",\"dimensions\":1536,\"minimumScore\":0.2,\"confirmed\":true,\"actor\":\"spoofed\"}"))
            .andExpect(status().isOk());
        verify(configuration).configure(new EmbeddingConfigurationService.EmbeddingUpdate(1,true,"embedding",1536,0.2,true),"real-admin");
    }
    @Test void manualIndexingEndpointsNoLongerExist() throws Exception {
        mvc.perform(post("/api/knowledge/embedding/index-next").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true,\"requestId\":\"00000000-0000-0000-0000-000000000001\"}"))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/knowledge/embedding/retry-failed").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true}"))
            .andExpect(status().isNotFound());
        verifyNoInteractions(configuration);
    }
    @Test void statusPublishesBatchAndAvailabilityWithoutCredentials() throws Exception {
        var settings=new EmbeddingSettings(1,false,"embedding",1536,0.2,"hash");
        when(configuration.status()).thenReturn(new EmbeddingConfigurationService.EmbeddingStatus(settings,false,false,
            new EmbeddingConfigurationService.EmbeddingCounts(70,64,6),
            new EmbeddingConfigurationService.EmbeddingIndexer(false,null,64,64,0,Instant.EPOCH)));
        mvc.perform(get("/api/knowledge/embedding").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.keyConfigured").value(false))
            .andExpect(jsonPath("$.counts.total").value(70)).andExpect(jsonPath("$.counts.ready").value(64))
            .andExpect(jsonPath("$.counts.pending").value(6)).andExpect(jsonPath("$.indexer.lastBatchSize").value(64))
            .andExpect(jsonPath("$.apiKey").doesNotExist()).andExpect(jsonPath("$.settings.apiKey").doesNotExist());
    }
}
