package io.rcagent.telemetry.logs;

import java.util.List;

public interface LogStore {
    void append(List<LogEntry> entries);
    /** Returns at most query.limit()+1 rows so callers can expose truncation without a count scan. */
    List<LogEntry> query(LogQuery query);
    record Pattern(String pattern,long count,String example) {}
    default List<Pattern> patterns(LogQuery query) {
        throw new UnsupportedOperationException("Pattern aggregation is not supported by this store");
    }
}
