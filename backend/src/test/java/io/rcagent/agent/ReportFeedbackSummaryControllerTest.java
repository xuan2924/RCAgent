package io.rcagent.agent;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Cross-task feedback reads follow the global GET=VIEWER rule; no task context is required. */
@WebMvcTest(
        controllers = ReportFeedbackSummaryController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class ReportFeedbackSummaryControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean ReportFeedbackService feedback;

    @Test
    void viewersReadTheAggregateWithWindowAndServiceFilters() throws Exception {
        var since = Instant.parse("2026-01-01T00:00:00Z");
        var until = Instant.parse("2026-01-02T00:00:00Z");
        when(feedback.summary(since, until, "orders"))
                .thenReturn(
                        new ReportFeedbackService.FeedbackSummaryView(
                                since,
                                until,
                                "orders",
                                3,
                                2,
                                1,
                                2.0 / 3.0,
                                List.of(
                                        new ReportFeedbackService.ServiceAccuracyView(
                                                "orders", 3, 2, 1, 2.0 / 3.0)),
                                List.of(
                                        new ReportFeedbackService.ErrorSampleView(
                                                "连接池配置遗漏",
                                                1,
                                                "人工确认",
                                                UUID.fromString(
                                                        "11111111-1111-1111-1111-111111111111"),
                                                Instant.parse("2026-01-01T12:00:00Z")))));

        mvc.perform(
                        get("/api/reports/feedback/summary")
                                .param("since", since.toString())
                                .param("until", until.toString())
                                .param("service", "orders")
                                .with(user("viewer").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.accurate").value(2))
                .andExpect(jsonPath("$.accurateRatio").value(2.0 / 3.0))
                .andExpect(jsonPath("$.services[0].service").value("orders"))
                .andExpect(jsonPath("$.topErrors[0].actualRootCause").value("连接池配置遗漏"))
                .andExpect(jsonPath("$.topErrors[0].occurrences").value(1));

        verify(feedback).summary(since, until, "orders");
    }

    @Test
    void anonymousCallersCannotReadFeedbackStatistics() throws Exception {
        mvc.perform(get("/api/reports/feedback/summary")).andExpect(status().isUnauthorized());
    }
}
