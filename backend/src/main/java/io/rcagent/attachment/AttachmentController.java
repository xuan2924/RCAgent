package io.rcagent.attachment;

import io.rcagent.task.TaskService;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tasks/{task}/attachments")
public class AttachmentController {
    public record AttachmentView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String filename,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String mediaType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int byteLength,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String uploadedBy,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant uploadedAt) {}

    private final AttachmentService attachments;
    private final TaskService tasks;

    public AttachmentController(AttachmentService attachments, TaskService tasks) {
        this.attachments = attachments;
        this.tasks = tasks;
    }

    @GetMapping
    public List<AttachmentView> list(@PathVariable UUID task) {
        tasks.get(task);
        return attachments.list(task).stream()
                .map(
                        item ->
                                new AttachmentView(
                                        item.id(),
                                        item.filename(),
                                        item.mediaType(),
                                        item.byteLength(),
                                        item.uploadedBy(),
                                        item.uploadedAt()))
                .toList();
    }

    @PostMapping(consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(
            @PathVariable UUID task, @RequestParam("file") MultipartFile file, Principal principal)
            throws IOException {
        tasks.get(task);
        attachments.upload(
                task,
                file.getOriginalFilename(),
                file.getContentType(),
                file.getBytes(),
                principal.getName());
    }
}
