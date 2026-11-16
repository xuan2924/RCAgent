package io.rcagent.workspace;

import io.rcagent.common.BusinessException;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;

/** Separate bounded control-plane lane. Stuck SDK calls retain a slot instead of spawning replacement threads. */
final class WorkspaceDockerCalls implements AutoCloseable {
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(0,2,1,TimeUnit.SECONDS,new SynchronousQueue<>(),task -> {
        var thread=new Thread(task,"workspace-docker-control"); thread.setDaemon(true); return thread;
    },new ThreadPoolExecutor.AbortPolicy());
    <T> T call(long deadline,Callable<T> operation) {
        long remaining=Math.min(TimeUnit.SECONDS.toNanos(2),deadline-System.nanoTime());
        if(remaining<=0) throw failed("WORKSPACE_CONTROL_TIMEOUT");
        Future<T> pending;
        try { pending=pool.submit(operation); }
        catch(RejectedExecutionException busy) { throw failed("WORKSPACE_CONTROL_BUSY"); }
        try { return pending.get(remaining,TimeUnit.NANOSECONDS); }
        catch(InterruptedException interrupted) { pending.cancel(true); Thread.currentThread().interrupt(); throw failed("WORKSPACE_CONTROL_INTERRUPTED"); }
        catch(TimeoutException timeout) { pending.cancel(true); throw failed("WORKSPACE_CONTROL_TIMEOUT"); }
        catch(ExecutionException failed) {
            if(failed.getCause() instanceof RuntimeException runtime) throw runtime;
            throw failed("WORKSPACE_CONTROL_FAILED");
        }
    }
    static long deadline(int seconds) { return System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds); }
    public void close() { pool.shutdownNow(); }
    private static BusinessException failed(String code) { return new BusinessException(code,"Docker控制面超时、忙或中断；保留不确定资源待核对",HttpStatus.CONFLICT); }
}
