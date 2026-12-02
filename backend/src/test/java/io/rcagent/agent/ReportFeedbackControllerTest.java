package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feedback reads follow the global GET=VIEWER rule; writes follow the repository-wide
 * POST=OPERATOR rule in {@link SecurityConfig}, like every other task-scoped write.
 */
@WebMvcTest(controllers = ReportFeedbackController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import(SecurityConfig.class)
class ReportFeedbackControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean TaskService tasks;
    @MockitoBean ReportFeedbackService feedback;

    static final UUID TASK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID RUN = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static ReportFeedbackService.ReportFeedbackView view(boolean accurate) {
        return new ReportFeedbackService.ReportFeedbackView(
                UUID.fromString("33333333-3333-3333-3333-333333333333"),
                RUN,
                TASK,
                accurate,
                "连接池配置遗漏",
                "已人工确认",
                "operator",
                Instant.parse("2026-12-03T01:00:00Z"),
                Instant.parse("2026-12-03T01:00:00Z"));
    }

    @Test
    void viewerReadsFeedbackOfThePublishedRun() throws Exception {
        when(feedback.list(TASK)).thenReturn(List.of(view(false)));

        mvc.perform(get("/api/tasks/{task}/report/feedback", TASK).with(user("viewer").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].runId").value(RUN.toString()))
                .andExpect(jsonPath("$[0].taskId").value(TASK.toString()))
                .andExpect(jsonPath("$[0].accurate").value(false))
                .andExpect(jsonPath("$[0].actualRootCause").value("连接池配置遗漏"))
                .andExpect(jsonPath("$[0].submittedBy").value("operator"));

        verify(tasks).get(TASK);
    }

    @Test
    void operatorSubmitsFeedbackWithTheServerPrincipalAndCsrf() throws Exception {
        when(feedback.submit(eq(TASK), eq("operator"), eq(true), eq("连接池配置遗漏"), isNull()))
                .thenReturn(view(true));

        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("operator").roles("OPERATOR"))
                        .with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"accurate":true,"actualRootCause":"连接池配置遗漏","submittedBy":"forged"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submittedBy").value("operator"))
                .andExpect(jsonPath("$.accurate").value(true));

        // The body cannot choose the submitter: the controller passes the authenticated principal.
        verify(feedback).submit(TASK, "operator", true, "连接池配置遗漏", null);
    }

    @Test
    void viewerCannotSubmitFeedbackAndCsrfIsRequired() throws Exception {
        String body = "{\"accurate\":true}";

        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("viewer").roles("VIEWER")).with(csrf())
                        .contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("operator").roles("OPERATOR"))
                        .contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        verifyNoInteractions(feedback);
    }

    @Test
    void unpublishedReportSubmissionReturnsAnExplicitConflict() throws Exception {
        when(feedback.submit(eq(TASK), eq("operator"), eq(true), isNull(), isNull()))
                .thenThrow(new BusinessException(
                        "REPORT_NOT_PUBLISHED", "报告尚未发布，无法提交反馈", HttpStatus.CONFLICT));

        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("operator").roles("OPERATOR")).with(csrf())
                        .contentType(APPLICATION_JSON).content("{\"accurate\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPORT_NOT_PUBLISHED"))
                .andExpect(jsonPath("$.message").value("报告尚未发布，无法提交反馈"));
    }

    @Test
    void rejectsMissingAccuracyAndOversizedTextBeforeTheService() throws Exception {
        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("operator").roles("OPERATOR")).with(csrf())
                        .contentType(APPLICATION_JSON).content("{\"note\":\"缺少 accurate\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        mvc.perform(post("/api/tasks/{task}/report/feedback", TASK)
                        .with(user("operator").roles("OPERATOR")).with(csrf())
                        .contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("accurate", true, "note", "x".repeat(4001)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(feedback);
    }

    @Test
    void unknownTaskIsNotFoundBeforeReadingFeedback() throws Exception {
        doThrow(new BusinessException("TASK_NOT_FOUND", "诊断任务不存在", HttpStatus.NOT_FOUND))
                .when(tasks).get(TASK);

        mvc.perform(get("/api/tasks/{task}/report/feedback", TASK).with(user("viewer").roles("VIEWER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));

        verifyNoInteractions(feedback);
    }
}
