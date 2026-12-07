package io.rcagent.attachment;

import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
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
    public static final int MAX_ATTACHMENTS_PER_TASK = 20;
    private static final Set<String> TERMINAL_TASK_STATES =
            Set.of("COMPLETED", "FAILED", "CANCELLED");

    /** The task row lock serializes the count check and insert for concurrent uploads. */
    @Transactional
    public void upload(UUID task, String filename, String mediaType, byte[] bytes, String actor) {
        validateFilename(filename);
        if (!supported(mediaType))
            throw new BusinessException(
                    "ATTACHMENT_TYPE_UNSUPPORTED",
                    "仅支持文本类附件（text/*、application/json、application/x-ndjson）",
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        if (bytes.length > MAX_BYTES)
            throw new BusinessException(
                    "ATTACHMENT_TOO_LARGE", "附件超过 1 MiB 上限", HttpStatus.PAYLOAD_TOO_LARGE);
        String status =
                mapper.status(task)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "ATTACHMENT_TASK_NOT_FOUND",
                                                "任务不存在",
                                                HttpStatus.NOT_FOUND));
        if (TERMINAL_TASK_STATES.contains(status))
            throw new BusinessException(
                    "ATTACHMENT_TASK_CLOSED",
                    "任务已进入终态，不能继续上传附件",
                    HttpStatus.CONFLICT);
        if (mapper.count(task) >= MAX_ATTACHMENTS_PER_TASK)
            throw new BusinessException(
                    "ATTACHMENT_LIMIT",
                    "单任务附件数量已达 20 个上限",
                    HttpStatus.CONFLICT);
        // Decode strictly rather than replacing malformed bytes: an invalid dump must be rejected
        // instead of silently stored with U+FFFD damage.
        String content = ObservationRedaction.redact(decodeUtf8(bytes));
        try {
            mapper.insert(UUID.randomUUID(), task, filename, mediaType, bytes.length, content, actor);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(
                    "ATTACHMENT_DUPLICATE", "同一任务下已存在同名附件", HttpStatus.CONFLICT);
        }
    }

    private static void validateFilename(String filename) {
        if (filename == null
                || filename.isBlank()
                || filename.length() > 240
                || filename.contains("..")
                || filename.indexOf('/') >= 0
                || filename.indexOf('\\') >= 0
                || filename.codePoints()
                        .anyMatch(point -> point == 0 || Character.isISOControl(point)))
            throw new BusinessException(
                    "ATTACHMENT_FILENAME_INVALID",
                    "附件文件名不能为空、超过240字符或包含路径/控制字符",
                    HttpStatus.BAD_REQUEST);
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException invalid) {
            throw new BusinessException(
                    "ATTACHMENT_ENCODING_INVALID",
                    "附件必须是合法 UTF-8 文本",
                    HttpStatus.BAD_REQUEST);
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
