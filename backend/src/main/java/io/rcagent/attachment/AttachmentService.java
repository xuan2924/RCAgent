package io.rcagent.attachment;

import io.rcagent.common.BusinessException;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Task-scoped read-only text attachments stored in PostgreSQL. */
@Service
public class AttachmentService {
    public record Slice(String content, int offset, int totalChars, Integer nextOffset) {}

    public record Item(
            UUID id,
            String filename,
            String mediaType,
            int byteLength,
            String uploadedBy,
            Instant uploadedAt) {}

    private final AttachmentMapper mapper;

    public AttachmentService(AttachmentMapper mapper) {
        this.mapper = mapper;
    }

    public static final int MAX_BYTES = 1_048_576;

    public void upload(UUID task, String filename, String mediaType, byte[] bytes, String actor) {
        if (!supported(mediaType))
            throw new BusinessException(
                    "ATTACHMENT_TYPE_UNSUPPORTED",
                    "仅支持文本类附件（text/*、application/json、application/x-ndjson）",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        if (bytes.length > MAX_BYTES)
            throw new BusinessException(
                    "ATTACHMENT_TOO_LARGE", "附件超过 1 MiB 上限", HttpStatus.PAYLOAD_TOO_LARGE);
        try {
            mapper.insert(
                    UUID.randomUUID(),
                    task,
                    filename,
                    mediaType,
                    bytes.length,
                    new String(bytes, StandardCharsets.UTF_8),
                    actor);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(
                    "ATTACHMENT_DUPLICATE", "同一任务下已存在同名附件", HttpStatus.CONFLICT);
        }
    }

    private static boolean supported(String mediaType) {
        return mediaType != null
                && (mediaType.startsWith("text/")
                        || mediaType.equals("application/json")
                        || mediaType.equals("application/x-ndjson"));
    }

    public List<Item> list(UUID task) {
        return mapper.list(task).stream()
                .map(
                        row ->
                                new Item(
                                        row.id(),
                                        row.filename(),
                                        row.mediaType(),
                                        row.byteLength(),
                                        row.uploadedBy(),
                                        row.uploadedAt()))
                .toList();
    }

    public Slice read(UUID task, String filename, int offset, int limit) {
        String text =
                mapper.content(task, filename)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "ATTACHMENT_NOT_FOUND", "附件不存在", HttpStatus.NOT_FOUND));
        offset = Math.max(0, Math.min(offset, text.length()));
        int end = (int) Math.min((long) text.length(), (long) offset + Math.max(0, limit));
        return new Slice(
                text.substring(offset, end), offset, text.length(), end < text.length() ? end : null);
    }
}
