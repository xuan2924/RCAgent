package io.rcagent.telemetry.changes;

import java.time.Instant;
import java.util.List;

/** Persistence seam for change events; the query adapter is independent of ingestion and other telemetry signals. */
public interface ChangeEventStore {
    /** Idempotent by event id: a retry keeps the first record and returns false. */
    boolean insert(ChangeEvent event);

    List<ChangeEvent> query(String service, Instant start, Instant end, ChangeType type, int limit, int offset);
}
