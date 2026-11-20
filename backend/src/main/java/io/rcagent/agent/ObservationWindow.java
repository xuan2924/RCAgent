package io.rcagent.agent;

import com.fasterxml.jackson.databind.JsonNode;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import java.time.*;
import java.time.temporal.ChronoUnit;
import org.springframework.http.HttpStatus;

/** One inward-rounded window for authorization, readiness, query and evidence navigation. */
record ObservationWindow(Instant start, Instant end) {
    static ObservationWindow resolve(TaskView task, JsonNode args) {
        Instant start = endpoint(args, "start", task.start()), end = endpoint(args, "end", task.end());
        if (start.isBefore(task.start()) || end.isAfter(task.end())) throw invalid();
        Instant lower = start.truncatedTo(ChronoUnit.MILLIS);
        if (!lower.equals(start)) lower = lower.plusMillis(1);
        Instant upper = end.truncatedTo(ChronoUnit.MILLIS);
        if (!lower.isBefore(upper)) throw invalid();
        return new ObservationWindow(lower, upper);
    }
    private static Instant endpoint(JsonNode args, String key, Instant fallback) {
        if (!args.hasNonNull(key)) return fallback;
        try { return Instant.parse(args.get(key).asText()); }
        catch (DateTimeException invalidTime) { throw invalid(); }
    }
    boolean broad() { return Duration.between(start,end).compareTo(Duration.ofHours(1)) > 0; }
    private static BusinessException invalid() { return new BusinessException("AGENT_TOOL_INVALID", "子窗口须在任务时间范围内且递增", HttpStatus.BAD_REQUEST); }
}
