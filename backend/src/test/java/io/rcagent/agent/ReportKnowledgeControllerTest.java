package io.rcagent.agent;

import io.rcagent.auth.SecurityConfig;
import java.util.UUID;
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

@WebMvcTest(controllers=ReportKnowledgeController.class, properties={"rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
    "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class ReportKnowledgeControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ReportKnowledgeService service;
    @Test void reportImportForwardsTheExplicitPublishedRunConfirmation() throws Exception {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        mvc.perform(post("/api/knowledge/reports/" + task).with(user("real-admin").roles("ADMIN")).with(csrf()).contentType("application/json")
            .content("{\"title\":\"case\",\"runId\":\"" + run + "\",\"confirmed\":true}")).andExpect(status().isOk());
        verify(service).importReport(task, new ReportKnowledgeService.ReportImport("case", run, true), "real-admin");
    }
}
