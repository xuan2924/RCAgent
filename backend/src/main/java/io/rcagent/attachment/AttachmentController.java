package io.rcagent.attachment;

import io.rcagent.task.TaskService;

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
            UUID id,
            String filename,
            String mediaType,
            int byteLength,
            String uploadedBy,
            Instant uploadedAt) {}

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
                        row ->
                                new AttachmentView(
                                        row.id(),
                                        row.filename(),
                                        row.mediaType(),
                                        row.byteLength(),
                                        row.uploadedBy(),
                                        row.uploadedAt()))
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
