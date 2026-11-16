package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;
import io.rcagent.telemetry.DataReadiness.Signal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/api/tasks/{id}/readiness")
public class ReadinessController {
    public record Request(@NotEmpty Set<@NotNull Signal> signals,DataReadiness.MetricSelection metric) {}
    private final TaskService tasks;
    private final ReadinessChecks checks;
    public ReadinessController(TaskService tasks,ReadinessChecks checks) { this.tasks=tasks; this.checks=checks; }
    @PostMapping public DataReadiness.Result check(@PathVariable UUID id,@Valid @RequestBody Request request) {
        var task=tasks.get(id);
        var from=task.end().minusSeconds(60);
        if (from.isBefore(task.start())) from=task.start();
        var to=task.end().truncatedTo(ChronoUnit.MILLIS);
        if (to.isBefore(task.end())) to=to.plusMillis(1);
        var target=new DataReadiness.Target(task.service(),from.truncatedTo(ChronoUnit.MILLIS),to,request.signals(),request.metric());
        try {
            // An administrator's read-only check does not claim or alter the diagnostic task lease.
            var result=checks.await(target,() -> {},ignored -> {});
            if (result.state()==DataReadiness.State.QUERY_FAILED)
                throw new BusinessException("READINESS_QUERY_FAILED","数据就绪检查读取失败，不能判断观测是否可见，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException("READINESS_INTERRUPTED","数据检查已中断，结果未确认",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
