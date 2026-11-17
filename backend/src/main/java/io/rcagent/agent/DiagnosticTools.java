package io.rcagent.agent;

import io.rcagent.task.TaskView;

import java.util.Set;

/** All tool arguments are untrusted; adapters enforce the task scope server-side. */
@FunctionalInterface
public interface DiagnosticTools {
    record Result(
            String source,
            String content,
            boolean hasObservations,
            Set<String> services,
            Set<String> traceIds) {
        public Result {
            services = Set.copyOf(services);
            traceIds = Set.copyOf(traceIds);
        }

        public Result(
                String source, String content, boolean hasObservations, Set<String> services) {
            this(source, content, hasObservations, services, Set.of());
        }
    }

    Result execute(TaskView task, DiagnosticModel.Call call, Runnable checkActive);
}
