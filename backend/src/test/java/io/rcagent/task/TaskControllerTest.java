package io.rcagent.task;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = TaskController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class})
class TaskControllerTest {
    private static final String BODY = "{\"symptom\":\"timeout\",\"service\":\"order-svc-prom\","
            + "\"start\":\"2026-01-01T00:00:00Z\",\"end\":\"2026-01-01T00:10:00Z\",\"requestId\":\"req-1\"}";

    @Autowired MockMvc mvc;
    @MockitoBean TaskService tasks;

    @Test void listForwardsOptionalFiltersAndCursor() throws Exception {
        when(tasks.list(any(TaskQuery.class))).thenReturn(java.util.List.of());

        mvc.perform(get("/api/tasks").with(user("admin").roles("ADMIN"))
                        .param("service", "orders")
                        .param("status", "RUNNING")
                        .param("sourceType", "ALERT")
                        .param("limit", "5"))
                .andExpect(status().isOk());

        org.mockito.Mockito.verify(tasks)
                .list(new TaskQuery(null, 5, "orders", "RUNNING", "ALERT"));
    }

    @Test void createResponseCarriesTheOriginalInputAndTheResolvedService() throws Exception {
        var start = Instant.parse("2026-01-01T00:00:00Z");
        var view = new TaskView(UUID.randomUUID(), "timeout", "orders", start, start.plusSeconds(600),
                "QUEUED", "admin", start, null);
        when(tasks.createResolved(any(), any())).thenReturn(new TaskService.CreatedTask(view,
                new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true)));

        mvc.perform(post("/api/tasks").with(user("admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.service").value("orders"))
                .andExpect(jsonPath("$.resolution.input").value("order-svc-prom"))
                .andExpect(jsonPath("$.resolution.service").value("orders"))
                .andExpect(jsonPath("$.resolution.domain").value("shop"))
                .andExpect(jsonPath("$.resolution.aliased").value(true));
    }
}
