package io.rcagent.task;

import java.util.concurrent.Semaphore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PgTaskWorker {
    private final Semaphore slots;
    private final MyBatisExecutionStore store;
    private final TaskExecution execution;
    private final DiagnosisPool pool;
    public PgTaskWorker(SchedulingProperties config, MyBatisExecutionStore store, TaskExecution execution, DiagnosisPool pool) {
        slots=new Semaphore(config.maxActiveRuns()); this.store=store; this.execution=execution; this.pool=pool;
    }
    @Scheduled(fixedDelayString="${rcagent.scheduling.poll-ms:350}")
    public void poll() {
        if (!slots.tryAcquire()) return;
        boolean submitted=false;
        try {
            var claim=store.claimNext();
            if (claim.isEmpty()) return;
            var run=claim.get();
            pool.execute(() -> {
                try { execution.executeClaimed(run.taskId(),run.runId()); }
                finally { slots.release(); }
            });
            submitted=true;
        } finally { if (!submitted) slots.release(); }
    }
}
