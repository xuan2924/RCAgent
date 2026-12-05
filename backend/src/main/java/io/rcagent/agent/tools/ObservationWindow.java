package io.rcagent.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import java.time.*;
import java.time.temporal.ChronoUnit;
import org.springframework.http.HttpStatus;

/** One inward-rounded window for authorization, readiness, query and evidence navigation. */
public record ObservationWindow(Instant start, Instant end) {
    public static ObservationWindow resolve(TaskView task, JsonNode args) {
        return resolve(
                task,
                args.hasNonNull("start") ? args.get("start").asText() : null,
                args.hasNonNull("end") ? args.get("end").asText() : null);
    }

    public static ObservationWindow resolve(TaskView task, String requestedStart, String requestedEnd) {
        Instant start = endpoint(requestedStart, task.start()), end = endpoint(requestedEnd, task.end());
        if (start.isBefore(task.start()) || end.isAfter(task.end())) throw invalid();
        Instant lower = start.truncatedTo(ChronoUnit.MILLIS);
        if (!lower.equals(start)) lower = lower.plusMillis(1);
        Instant upper = end.truncatedTo(ChronoUnit.MILLIS);
        if (!lower.isBefore(upper)) throw invalid();
        return new ObservationWindow(lower, upper);
    }
    private static Instant endpoint(String requested, Instant fallback) {
        if (requested == null) return fallback;
        try { return Instant.parse(requested); }
        catch (DateTimeException invalidTime) { throw invalid(); }
    }
    public boolean broad() { return Duration.between(start,end).compareTo(Duration.ofHours(1)) > 0; }
    private static BusinessException invalid() { return new BusinessException("AGENT_TOOL_INVALID", "子窗口须在任务时间范围内且递增", HttpStatus.BAD_REQUEST); }
}
