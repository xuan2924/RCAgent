package io.rcagent.task;

import java.util.UUID;

/** One page of the task list plus optional exact-match filters. Blank filters mean "no filter". */
public record TaskQuery(UUID before, int limit, String service, String status, String sourceType) {
    public TaskQuery {
        service = blankToNull(service);
        status = blankToNull(status);
        sourceType = blankToNull(sourceType);
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
