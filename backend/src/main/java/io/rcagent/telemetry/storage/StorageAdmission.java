package io.rcagent.telemetry.storage;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.util.concurrent.Semaphore;

/**
 * Bounded write admission only. Reads are isolated by {@code ReadBulkheads}; a second shared read gate would silently
 * couple UI and Agent capacity. Write permits cover every OTLP consumer thread (3 signals x 2 threads) plus headroom,
 * so local permit contention can never masquerade as a storage outage.
 */
@Component
public class StorageAdmission {
    static final int DEFAULT_WRITE_PERMITS = 8;
    private final Semaphore writes;

    public StorageAdmission() { this(DEFAULT_WRITE_PERMITS); }

    StorageAdmission(int writePermits) {
        if (writePermits < 1) throw new IllegalArgumentException("At least one write permit is required");
        this.writes = new Semaphore(writePermits);
    }

    public Permit acquireWrite() {
        if (!writes.tryAcquire()) throw new BusinessException("TELEMETRY_BUSY", "诊断数据存储繁忙，请稍后重试", HttpStatus.TOO_MANY_REQUESTS);
        return new Permit(writes);
    }

    public static final class Permit implements AutoCloseable {
        private final Semaphore budget;
        private boolean closed;
        private Permit(Semaphore budget) { this.budget = budget; }
        @Override public synchronized void close() { if (!closed) { closed = true; budget.release(); } }
    }
}
