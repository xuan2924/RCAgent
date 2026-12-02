package io.rcagent.telemetry;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.task.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import java.util.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@WebMvcTest(controllers=ReadinessController.class,properties={"rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class ReadinessControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean TaskService tasks;
    @MockitoBean ReadinessChecks checks;
    private final UUID id=UUID.randomUUID();
    private final String body="{\"signals\":[\"LOGS\",\"METRICS\"],\"metric\":{\"name\":\"log.error.count\",\"kind\":\"COUNTER\"}}";
    @BeforeEach void task() {
        when(tasks.get(id)).thenReturn(new TaskView(id,"symptom","orders",Instant.parse("2026-01-01T00:00:00.123456789Z"),
                Instant.parse("2026-01-01T00:15:00.123456789Z"),"RUNNING","admin",Instant.parse("2026-01-01T00:15:00Z"),null));
    }
    @Test void requiresAdministratorAndCsrf() throws Exception {
        mvc.perform(post("/api/tasks/"+id+"/readiness").with(csrf()).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/tasks/"+id+"/readiness").with(user("admin").roles("ADMIN")).contentType("application/json").content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(checks);
    }
    @Test void boundsTheProbeWindowAndReportsInsufficiencyWithoutChangingTheTask() throws Exception {
        when(checks.await(any(),any(),any())).thenAnswer(invocation -> new DataReadiness.Result(DataReadiness.State.INSUFFICIENT_DATA,
                invocation.getArgument(0),3,2000,Map.of(DataReadiness.Signal.LOGS,DataReadiness.Availability.NOT_OBSERVED,DataReadiness.Signal.METRICS,DataReadiness.Availability.OBSERVED)));
        mvc.perform(post("/api/tasks/"+id+"/readiness").with(user("admin").roles("ADMIN")).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("INSUFFICIENT_DATA"))
                .andExpect(jsonPath("$.target.start").value("2026-01-01T00:14:00.123Z"))
                .andExpect(jsonPath("$.target.end").value("2026-01-01T00:15:00.124Z"))
                .andExpect(jsonPath("$.coverage").value("UNKNOWN"));
        verify(tasks).get(id); verifyNoMoreInteractions(tasks);
    }
    @Test void failedStorageIsAServiceErrorNotMissingData() throws Exception {
        when(checks.await(any(),any(),any())).thenAnswer(invocation -> new DataReadiness.Result(DataReadiness.State.QUERY_FAILED,
                invocation.getArgument(0),3,2000,Map.of(DataReadiness.Signal.LOGS,DataReadiness.Availability.QUERY_FAILED)));
        mvc.perform(post("/api/tasks/"+id+"/readiness").with(user("admin").roles("ADMIN")).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("READINESS_QUERY_FAILED"));
    }
    @Test void metricsRequireAnExplicitSelector() throws Exception {
        mvc.perform(post("/api/tasks/"+id+"/readiness").with(user("admin").roles("ADMIN")).with(csrf()).contentType("application/json").content("{\"signals\":[\"METRICS\"]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(checks);
    }
}
