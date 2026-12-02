package io.rcagent.attachment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
        controllers = AttachmentController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class AttachmentControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean AttachmentService attachments;
    @MockitoBean TaskService tasks;

    final UUID task = UUID.randomUUID();
    final MockMultipartFile file =
            new MockMultipartFile("file", "app.log", "text/plain", "hello".getBytes());

    @Test void uploadRequiresCsrfAndRecordsTheAuthenticatedActor() throws Exception {
        String path = "/api/tasks/" + task + "/attachments";
        mvc.perform(multipart(path).file(file)).andExpect(status().isForbidden());
        mvc.perform(multipart(path).file(file).with(user("real-admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(attachments);
        mvc.perform(multipart(path).file(file).with(user("real-admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(attachments).upload(task, "app.log", "text/plain", "hello".getBytes(), "real-admin");
    }

    @Test void rejectionsSurfaceTheExplicitCodeAndStatus() throws Exception {
        doThrow(new BusinessException("ATTACHMENT_TOO_LARGE", "附件超过 1 MiB 上限", HttpStatus.PAYLOAD_TOO_LARGE))
                .when(attachments).upload(any(), any(), any(), any(), any());
        mvc.perform(multipart("/api/tasks/" + task + "/attachments").file(file)
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("ATTACHMENT_TOO_LARGE"));
    }

    @Test void uploadNeedsOperatorWhileListingNeedsOnlyViewer() throws Exception {
        String path = "/api/tasks/" + task + "/attachments";
        mvc.perform(multipart(path).file(file).with(user("viewer").roles("VIEWER")).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        verifyNoInteractions(attachments);
        mvc.perform(get(path).with(user("viewer").roles("VIEWER"))).andExpect(status().isOk());
        mvc.perform(multipart(path).file(file).with(user("operator").roles("OPERATOR")).with(csrf()))
                .andExpect(status().isNoContent());
        verify(attachments).upload(task, "app.log", "text/plain", "hello".getBytes(), "operator");
    }

    @Test void listReturnsMetadataWithoutContent() throws Exception {
        when(attachments.list(task)).thenReturn(List.of(
                new AttachmentService.Item(UUID.randomUUID(), "app.log", "text/plain", 5, "admin", Instant.EPOCH)));
        mvc.perform(get("/api/tasks/" + task + "/attachments").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].filename").value("app.log"))
                .andExpect(jsonPath("$[0].byteLength").value(5))
                .andExpect(jsonPath("$[0].content").doesNotExist());
    }
}
