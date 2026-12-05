package io.rcagent.auth;

import io.rcagent.task.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers = {TaskController.class, SessionController.class, io.rcagent.telemetry.ingest.KafkaTelemetryHealthController.class}, properties = {
    "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN", "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class RoleAccessTest {
    @Autowired MockMvc mvc;
    @MockitoBean TaskService tasks;
    @MockitoBean io.rcagent.telemetry.ingest.KafkaTelemetryHealth health;

    @Test void everyRoleCanReadItsOwnSessionAndRoles() throws Exception {
        for (String role : new String[] {"VIEWER", "OPERATOR", "APPROVER", "ADMIN"})
            mvc.perform(get("/api/session").with(user("u").roles(role))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.roles[0]").value(role));
    }

    @Test void viewerCannotWriteTasksButOperatorReachesTheHandler() throws Exception {
        mvc.perform(post("/api/tasks").with(user("v").roles("VIEWER")).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tasks").with(user("o").roles("OPERATOR")).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test void onlyAdminReadsKafkaHealth() throws Exception {
        for (String role : new String[] {"VIEWER", "OPERATOR", "APPROVER"})
            mvc.perform(get("/api/telemetry/kafka-health").with(user("u").roles(role))).andExpect(status().isForbidden());
        mvc.perform(get("/api/telemetry/kafka-health").with(user("a").roles("ADMIN"))).andExpect(status().isOk());
    }
}
