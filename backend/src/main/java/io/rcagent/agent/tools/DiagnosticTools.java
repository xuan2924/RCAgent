package io.rcagent.agent.tools;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.task.TaskView;

import java.util.Set;

/** All tool arguments are untrusted; adapters enforce the task scope server-side. */
@FunctionalInterface
public interface DiagnosticTools {
    record EvidenceScope(String service,String queryStart,String queryEnd,String baselineStart,String baselineEnd,String instance,
                         String labelKey,String labelValue,boolean sourceTruncated,boolean viewTruncated) {}
    record Result(
            String source,
            String content,
            boolean hasObservations,
            Set<String> services,
            Set<String> traceIds, EvidenceScope scope, boolean ingestionLagging) {
        public Result(String source,String content,boolean hasObservations,Set<String> services,Set<String> traceIds,EvidenceScope scope) {
            this(source,content,hasObservations,services,traceIds,scope,false);
        }
        public Result(String source,String content,boolean hasObservations,Set<String> services,Set<String> traceIds) {
            this(source,content,hasObservations,services,traceIds,null,false);
        }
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
