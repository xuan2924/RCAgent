package io.rcagent.knowledge;

import io.rcagent.auth.SecurityConfig;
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
    @MockitoBean EmbeddingIndexService indexing;
    @Test void indexingRequiresSessionCsrfAndUsesAuthenticatedActor() throws Exception {
        mvc.perform(get("/api/knowledge/embedding")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/knowledge/embedding/index-next").with(user("admin").roles("ADMIN"))
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true}")).andExpect(status().isForbidden());
        verifyNoInteractions(configuration, indexing);
        mvc.perform(post("/api/knowledge/embedding/index-next").with(user("real-admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true,\"requestId\":\"00000000-0000-0000-0000-000000000001\",\"actor\":\"spoofed\"}")).andExpect(status().isOk());
        verify(indexing).indexNext(1,true,"real-admin",java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }
    @Test void lookupNeverAdmitsAnIndexingCommand() throws Exception {
        var id = java.util.UUID.randomUUID();
        String url = "/api/knowledge/embedding/requests/" + id;
        when(indexing.request(id)).thenReturn(new EmbeddingIndexService.IndexResult("FAILED", id))
                .thenThrow(new io.rcagent.common.BusinessException("EMBEDDING_REQUEST_NOT_FOUND", "索引请求不存在", org.springframework.http.HttpStatus.NOT_FOUND));
        mvc.perform(get(url).with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("FAILED"));
        mvc.perform(get(url).with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
        verify(indexing, times(2)).request(id);
        verifyNoMoreInteractions(indexing);
        verifyNoInteractions(configuration);
    }

    @Test void generationRequiresStableRequestIdentity() throws Exception {
        mvc.perform(post("/api/knowledge/embedding/index-next").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(configuration, indexing);
    }
    @Test void successfulRetryReturnsNoContentRatherThanEmptyJson() throws Exception {
        mvc.perform(post("/api/knowledge/embedding/retry-failed").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"version\":1,\"confirmed\":true}"))
            .andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(configuration).retryFailed(1,true,"admin");
    }
    @Test void statusPublishesAvailabilityNotCredentials() throws Exception {
        var settings=new EmbeddingSettings(1,false,"embedding",2,0.2,"hash");
        when(configuration.status()).thenReturn(new EmbeddingConfigurationService.Status(settings,false,false,new EmbeddingConfigurationService.Counts(0,0,0,0),"IDLE"));
        mvc.perform(get("/api/knowledge/embedding").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.keyConfigured").value(false)).andExpect(jsonPath("$.executionState").value("IDLE"))
            .andExpect(jsonPath("$.apiKey").doesNotExist()).andExpect(jsonPath("$.settings.apiKey").doesNotExist());
    }
}
