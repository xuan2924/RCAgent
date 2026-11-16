package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

/** Shared by administrator checks and future diagnostic tools; no separate unbounded executor. */
@Service
public class ReadinessChecks {
    private final DataReadiness readiness;
    private final Semaphore admission=new Semaphore(2);
    public ReadinessChecks(DataReadiness readiness) { this.readiness=readiness; }
    public DataReadiness.Result await(DataReadiness.Target target,Runnable control,Consumer<DataReadiness.Result> progress) throws InterruptedException {
        if (!admission.tryAcquire()) throw new BusinessException("READINESS_BUSY","数据就绪检查繁忙，请稍后重试",HttpStatus.TOO_MANY_REQUESTS);
        try { return readiness.await(target,control,progress); }
        finally { admission.release(); }
    }
}
