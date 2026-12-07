package io.rcagent.task;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.common.BusinessException;
import io.rcagent.telemetry.read.TelemetryTime;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class TaskService {
    private static final Set<String> SOURCE_TYPES = Set.of("MANUAL", "ALERT");
    private static final Pattern SERVICE_FILTER = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");

    private final MyBatisTaskStore store;
    private final ExecutionStore execution;
    private final ApplicationEventPublisher events;
    private final ServiceAliasService aliases;

    public TaskService(
            MyBatisTaskStore store,
            ExecutionStore execution,
            ServiceAliasService aliases,
            ApplicationEventPublisher events) {
        this.store = store;
        this.execution = execution;
        this.aliases = aliases;
        this.events = events;
    }

    /** The event is published after commit so no thread is interrupted for a rolled-back cancel. */
    @Transactional
    public void cancel(UUID id) {
        execution.cancel(id);
        events.publishEvent(new TaskCancelled(id));
    }

    /** Task plus how the requested service name was resolved; the original input is not persisted on the task. */
    public record CreatedTask(TaskView task, ServiceAliasService.Resolution resolution) {}

    public CreatedTask createResolved(TaskRequest request, String administrator) {
        validateWindow(request);
        var resolution = aliases.resolve(request.service(), request.domain());
        return new CreatedTask(create(request, administrator, resolution), resolution);
    }

    public TaskView create(TaskRequest request, String administrator) {
        validateWindow(request);
        return create(request, administrator, aliases.resolve(request.service(), request.domain()));
    }

    private static void validateWindow(TaskRequest request) {
        // Reject at creation what every telemetry query would reject at execution time.
        if (request.start() == null
                || request.end() == null
                || !TelemetryTime.supported(request.start())
                || !TelemetryTime.supportedEnd(request.end())
                || !millisecondAligned(request.start())
                || !millisecondAligned(request.end())
                || !request.start().isBefore(request.end())
                || Duration.between(request.start(), request.end()).compareTo(Duration.ofHours(24))
                        > 0) {
            throw new BusinessException(
                    "INVALID_WINDOW",
                    "时间范围须为毫秒对齐的 UTC 时间、递增且不超过 24 小时",
                    HttpStatus.BAD_REQUEST);
        }
    }

    private static boolean millisecondAligned(Instant value) {
        return value.getNano() % 1_000_000 == 0;
    }

    private TaskView create(
            TaskRequest request, String administrator, ServiceAliasService.Resolution resolution) {
        String digest = digest(request);
        var receipt = store.findManual(administrator, request.requestId());
        if (receipt.isPresent()) return replay(receipt.get(), digest);
        String canonicalService = resolution.service();
        var task =
                new TaskView(
                        UUID.randomUUID(),
                        request.symptom(),
                        canonicalService,
                        request.start(),
                        request.end(),
                        TaskStatus.QUEUED.name(),
                        administrator,
                        Instant.now(),
                        null);
        try {
            return store.insertManual(task, request.requestId(), digest);
        } catch (DataIntegrityViolationException collision) {
            // insertManual's transaction has rolled back; read the committed winner.
            return replay(store.findManual(administrator, request.requestId()).orElseThrow(() -> collision), digest);
        }
    }

    private TaskView replay(TaskReceipt receipt, String digest) {
        receipt.requireSameIntent(digest);
        return get(receipt.id());
    }

    private static String digest(TaskRequest request) {
        // All fields before symptom cannot contain newlines; free-form symptom is last. Absent domain is the empty string.
        String payload =
                String.join(
                        "\n",
                        request.start().toString(),
                        request.end().toString(),
                        request.service(),
                        request.domain() == null ? "" : request.domain(),
                        request.symptom());
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public TaskView get(UUID id) {
        return store.find(id)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "TASK_NOT_FOUND", "诊断任务不存在", HttpStatus.NOT_FOUND));
    }

    public List<TaskView> list(UUID before, int limit) {
        return list(new TaskQuery(before, limit, null, null, null));
    }

    public List<TaskView> list(TaskQuery query) {
        validateQuery(query);
        if (query.before() != null) get(query.before()); // Invalid cursors are errors, not empty pages.
        return store.list(query);
    }

    private static void validateQuery(TaskQuery query) {
        if (query.limit() < 1 || query.limit() > 100)
            throw new BusinessException("INVALID_LIMIT", "每页须为 1–100 条", HttpStatus.BAD_REQUEST);
        if (query.service() != null && !SERVICE_FILTER.matcher(query.service()).matches())
            throw invalidFilter();
        if (query.status() != null && TaskStatus.fromWire(query.status()) == TaskStatus.UNKNOWN)
            throw invalidFilter();
        if (query.sourceType() != null && !SOURCE_TYPES.contains(query.sourceType()))
            throw invalidFilter();
    }

    private static BusinessException invalidFilter() {
        return new BusinessException(
                "INVALID_FILTER", "任务筛选条件无效", HttpStatus.BAD_REQUEST);
    }
}
