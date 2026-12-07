package io.rcagent.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.attachment.AttachmentMapper;
import io.rcagent.attachment.AttachmentService;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AttachmentDiagnosticToolsTest {
    final UUID taskId = UUID.randomUUID();
    final TaskView task = new TaskView(taskId, "", "orders", Instant.EPOCH, Instant.EPOCH, "RUNNING", "admin", Instant.EPOCH, null);
    final AttachmentMapper mapper = mock(AttachmentMapper.class);
    final AttachmentDiagnosticTools tools = new AttachmentDiagnosticTools(new AttachmentService(mapper), new ObjectMapper());

    private DiagnosticModel.Call call(String arguments) {
        return new DiagnosticModel.Call("c1", "read_attachment", arguments);
    }

    @Test void readIsBoundedAndReportsHowToContinue() throws Exception {
        when(mapper.content(taskId, "app.log")).thenReturn(Optional.of("x".repeat(20000)));
        var result = tools.execute(task, call("{\"filename\":\"app.log\",\"offset\":0,\"limit\":100000}"), () -> {});
        var body = new ObjectMapper().readTree(result.content());
        assertThat(result.source()).isEqualTo("TASK_ATTACHMENT");
        assertThat(result.hasObservations()).isFalse();
        assertThat(body.path("content").asText()).hasSize(8000);
        assertThat(body.path("nextOffset").asInt()).isEqualTo(8000);
        assertThat(body.path("totalChars").asInt()).isEqualTo(20000);
        assertThat(body.path("filename").asText()).isEqualTo("app.log");
    }

    @Test void listAttachmentsReturnsMetadataOnlyAndIsReadOnly() throws Exception {
        when(mapper.list(taskId)).thenReturn(java.util.List.of(
                new AttachmentMapper.Row(UUID.randomUUID(), "thread-dump.txt", "text/plain", 4096,
                        "admin", Instant.EPOCH)));
        var result = tools.execute(task,
                new DiagnosticModel.Call("l1", "list_attachments", "{}"), () -> {});
        var body = new ObjectMapper().readTree(result.content());
        assertThat(result.source()).isEqualTo("TASK_ATTACHMENT");
        assertThat(result.hasObservations()).isFalse();
        assertThat(body.at("/attachments/0/filename").asText()).isEqualTo("thread-dump.txt");
        assertThat(body.at("/attachments/0/byteLength").asInt()).isEqualTo(4096);
        assertThat(body.at("/attachments/0/content").isMissingNode()).isTrue();
    }

    @Test void unknownArgumentsAreRejected() {
        var failure = catchThrowableOfType(BusinessException.class,
                () -> tools.execute(task, call("{\"filename\":\"a\",\"path\":\"/etc/passwd\"}"), () -> {}));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("AGENT_TOOL_INVALID");
    }

    @Test void missingAttachmentIsAnExplicitNotFound() {
        when(mapper.content(taskId, "nope.log")).thenReturn(Optional.empty());
        var failure = catchThrowableOfType(BusinessException.class,
                () -> tools.execute(task, call("{\"filename\":\"nope.log\"}"), () -> {}));
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("ATTACHMENT_NOT_FOUND");
        assertThat(failure.status().value()).isEqualTo(404);
    }
}
