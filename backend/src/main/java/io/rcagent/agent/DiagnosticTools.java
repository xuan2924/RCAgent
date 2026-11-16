package io.rcagent.agent;

import io.rcagent.task.TaskView;
import java.util.Set;

/** All tool arguments are untrusted; adapters enforce the task scope server-side. */
@FunctionalInterface
public interface DiagnosticTools {
    record Result(String source, String content, boolean hasObservations, Set<String> services) {
        public Result { services = Set.copyOf(services); }
    }
    Result execute(TaskView task, DiagnosticModel.Call call, Runnable checkActive);
}
