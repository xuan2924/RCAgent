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

@WebMvcTest(controllers=KnowledgeController.class, properties={"rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
    "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class KnowledgeControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean KnowledgeService service;
    @Test void importsRequireAuthenticationCsrfAndUseTrustedIdentity() throws Exception {
        String body = "{\"title\":\"manual\",\"content\":\"checks\",\"source\":\"runbook\",\"confirmed\":true,\"actor\":\"spoofed\"}";
        mvc.perform(get("/api/knowledge")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/knowledge").with(user("real-admin").roles("ADMIN")).contentType("application/json").content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
        mvc.perform(post("/api/knowledge").with(user("real-admin").roles("ADMIN")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk());
        verify(service).create(new KnowledgeService.Write("manual", "checks", "runbook", null, true), "real-admin");
    }
}
