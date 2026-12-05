package io.rcagent.telemetry.storage;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.util.concurrent.Semaphore;

@Component
public class StorageAdmission {
    public enum Access { READ, WRITE }
    private final Semaphore reads=new Semaphore(4);
    private final Semaphore writes=new Semaphore(2);
    public Permit acquire(Access access) {
        Semaphore budget=access==Access.READ ? reads : writes;
        if (!budget.tryAcquire()) throw new BusinessException("TELEMETRY_BUSY","诊断数据存储繁忙，请稍后重试",HttpStatus.TOO_MANY_REQUESTS);
        return new Permit(budget);
    }
    public static final class Permit implements AutoCloseable {
        private final Semaphore budget;
        private boolean closed;
        private Permit(Semaphore budget) { this.budget=budget; }
        @Override public synchronized void close() { if (!closed) { closed=true; budget.release(); } }
    }
}
