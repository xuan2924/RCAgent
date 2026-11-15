package io.rcagent.telemetry;

import java.util.List;

public interface LogStore {
    void append(List<LogEntry> entries);
    /** Returns at most query.limit()+1 rows so callers can expose truncation without a count scan. */
    List<LogEntry> query(LogQuery query);
}
