package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Shared observed materials, not shared model conversation or private reasoning. */
public final class RunEvidence {
    /** Service-scope expansion stops after three observed hops from the task service. */
    public static final int MAX_HOP_DEPTH = 3;
    /** Hard cap on services any single run may query, regardless of graph shape. */
    public static final int MAX_INVESTIGATION_SERVICES = 20;

    private final UUID task, run;
    private final ObjectMapper json;
    private final Map<UUID, DiagnosticTools.Result> records = new ConcurrentHashMap<>();
    /** Evidence whose content actually entered the model conversation; report citations must be read. */
    private final Set<UUID> viewed = ConcurrentHashMap.newKeySet();

    public RunEvidence(UUID task, UUID run) {
        this(task, run, new ObjectMapper());
    }

    public RunEvidence(UUID task, UUID run, ObjectMapper json) {
        this.task = task;
        this.run = run;
        this.json = Objects.requireNonNull(json);
    }

    public void requireOwner(UUID task, UUID run) {
        if (!this.task.equals(task) || !this.run.equals(run))
            throw new BusinessException(
                    "EVIDENCE_RUN_MISMATCH", "证据账本不属于当前运行", HttpStatus.CONFLICT);
    }

    private String taskService;
    private final Map<String, UUID> investigationServices = new LinkedHashMap<>();

    public synchronized void initializeService(String service) {
        if (taskService != null && !taskService.equals(service)) throw scopeDenied();
        taskService = service;
        investigationServices.putIfAbsent(service, run);
    }

    public synchronized Map<String, UUID> investigationServices() {
        return Map.copyOf(investigationServices);
    }

    public synchronized String requireQueryableService(String requestedService) {
        if (requestedService == null || requestedService.isBlank()) return taskService;
        if (!validService(requestedService) || !investigationServices.containsKey(requestedService))
            throw scopeDenied();
        return requestedService;
    }

    public synchronized void saved(UUID id, DiagnosticTools.Result result) {
        currentRunObservation |= observationQuery(result);
        restored(id, result);
    }

    /** Marks evidence as injected into the model conversation; only these ids may be cited. */
    public void viewed(UUID id) {
        if (records.containsKey(id)) viewed.add(id);
    }

    public boolean isViewed(UUID id) {
        return viewed.contains(id);
    }

    private boolean currentRunObservation;

    public synchronized boolean hasCurrentRunObservationQuery() {
        return currentRunObservation;
    }

    public synchronized void restored(UUID id, DiagnosticTools.Result result) {
        records.put(id, result);
        if (taskService == null
                || !Set.of("CLICKHOUSE_GET_TRACE", "CLICKHOUSE_QUERY_TOPOLOGY")
                        .contains(result.source())) return;
        try {
            var root = json.readTree(result.content());
            var observed = root.path("observations");
            // A truncated result cannot prove that the retained edges are the unambiguous set.
            // The multi-signal envelope truncates the model-facing view below the traced source
            // data, so agentViewTruncated is evidence of truncation too.
            if (root.path("truncated").asBoolean()
                    || root.path("agentViewTruncated").asBoolean()
                    || observed.path("truncated").asBoolean()) return;
            var graph = new LinkedHashMap<String, Set<String>>();
            var services = new HashMap<String, String>();
            if (result.source().equals("CLICKHOUSE_GET_TRACE")) {
                // A trace containing any conflicting span is ambiguous as a whole; it may be
                // displayed and cited, but it can never expand query authority.
                for (var node : observed.path("nodes"))
                    if (!node.path("conflictingVariants").isEmpty()) return;
                var nodes = new HashMap<String, com.fasterxml.jackson.databind.JsonNode>();
                for (var node : observed.path("nodes")) {
                    String span = node.path("span").path("spanId").asText();
                    nodes.put(span, node);
                    services.put(span, node.path("span").path("service").asText());
                }
                nodes.forEach(
                        (span, node) -> {
                            String parent = node.path("span").path("parentSpanId").asText();
                            if (node.path("depth").asInt() > 0 && nodes.containsKey(parent))
                                connect(graph, span, parent);
                        });
            } else {
                // Conflicting spans make the aggregated topology ambiguous for scope expansion.
                for (var node : observed.path("nodes"))
                    if (node.path("conflictingSpans").asInt(0) > 0) return;
                for (var node : observed.path("nodes")) {
                    String service = node.path("service").asText();
                    services.put(service, service);
                }
                for (var edge : observed.path("edges")) {
                    String source = edge.path("source").asText(),
                            target = edge.path("target").asText();
                    if (services.containsKey(source) && services.containsKey(target))
                        connect(graph, source, target);
                }
            }
            // Collapse span-level edges to service-level hops: a span chain inside one service is
            // not an extra topological hop. Expansion stops after three service hops.
            var serviceGraph = new LinkedHashMap<String, Set<String>>();
            graph.forEach(
                    (left, neighbors) -> {
                        String leftService = services.get(left);
                        if (!validService(leftService)) return;
                        for (String right : neighbors) {
                            String rightService = services.get(right);
                            if (validService(rightService) && !leftService.equals(rightService))
                                connect(serviceGraph, leftService, rightService);
                        }
                    });
            var pending = new ArrayDeque<String>();
            var depth = new HashMap<String, Integer>();
            // A downstream topology query is anchored at the authorized service that was queried,
            // not only at the original task service, so A -> B -> C can continue past B.
            var starts = new LinkedHashSet<String>();
            starts.add(taskService);
            for (String service : result.services())
                if (investigationServices.containsKey(service)) starts.add(service);
            for (String service : starts) {
                pending.add(service);
                depth.put(service, 0);
            }
            while (!pending.isEmpty()) {
                String service = pending.removeFirst();
                int currentDepth = depth.getOrDefault(service, MAX_HOP_DEPTH);
                if (currentDepth <= MAX_HOP_DEPTH
                        && investigationServices.size() < MAX_INVESTIGATION_SERVICES)
                    investigationServices.putIfAbsent(service, id);
                if (currentDepth >= MAX_HOP_DEPTH) continue;
                for (String next : serviceGraph.getOrDefault(service, Set.of())) {
                    if (!depth.containsKey(next)) {
                        depth.put(next, currentDepth + 1);
                        pending.addLast(next);
                    }
                }
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // Unparseable content is display-only and cannot grant additional scope.
        }
    }

    private static void connect(Map<String, Set<String>> graph, String left, String right) {
        graph.computeIfAbsent(left, ignored -> new LinkedHashSet<>()).add(right);
        graph.computeIfAbsent(right, ignored -> new LinkedHashSet<>()).add(left);
    }

    private static boolean validService(String service) {
        return service != null && service.matches("[a-zA-Z0-9._:-]{1,128}");
    }

    private static BusinessException scopeDenied() {
        return new BusinessException(
                "AGENT_SCOPE_DENIED", "服务未被当前运行的无歧义观测关系授权", HttpStatus.FORBIDDEN);
    }

    public Map<UUID, DiagnosticTools.Result> snapshot() {
        return Map.copyOf(records);
    }

    private static boolean observationQuery(DiagnosticTools.Result result) {
        return result != null && ToolDefinitions.observationSource(result.source());
    }

    public void validate(DiagnosticReport report) {
        report.validateRecommendations();
        var snapshot = snapshot();
        // Existence is checked with allMatch: no referenced id outside this run may slip through.
        if (!report.allEvidenceIds().stream().allMatch(snapshot::containsKey))
            throw new BusinessException(
                    "REPORT_REFERENCE_INVALID", "证据引用不属于当前运行", HttpStatus.UNPROCESSABLE_ENTITY);
        // Knowing an evidence id is not the same as having read it. A hallucinated or merely
        // saved-but-never-injected id cannot support a report; the model must cite viewed material.
        if (!report.allEvidenceIds().stream().allMatch(viewed::contains))
            throw new BusinessException(
                    "REPORT_UNREAD_EVIDENCE",
                    "报告引用了未进入模型上下文的证据；请先读取或引用预取摘要",
                    HttpStatus.UNPROCESSABLE_ENTITY);
        Map<UUID, Boolean> observed = new HashMap<>();
        Map<UUID, Set<String>> traces = new HashMap<>();
        Set<String> services = new HashSet<>();
        snapshot.forEach(
                (id, result) -> {
                    observed.put(id, observationQuery(result) && result.hasObservations());
                    traces.put(id, result.traceIds());
                    services.addAll(result.services());
                });
        report.validate(observed, services, traces);
        // A window the ingestion watermark has not reached cannot support a "no anomaly" conclusion.
        if (report.verdict() == DiagnosticReport.Verdict.NO_ANOMALY_OBSERVED
                && report.observations().stream().flatMap(observation -> observation.evidenceIds().stream())
                        .map(snapshot::get).anyMatch(result -> result != null && result.ingestionLagging()))
            throw new BusinessException("REPORT_INGESTION_LAGGING", "所引观测窗口入库水位落后，不能给出未观测到异常结论", HttpStatus.UNPROCESSABLE_ENTITY);
        for (var source : report.suspectedSources()) {
            if (source.evidenceIds().stream().map(snapshot::get).noneMatch(result ->
                    observationQuery(result) && result.hasObservations() && result.services().contains(source.service())))
                throw new BusinessException("REPORT_SERVICE_INVALID", "所引观测不包含疑似来源服务", HttpStatus.UNPROCESSABLE_ENTITY);
        }
        // A knowledge-only reference can never support a positive or a "no anomaly" conclusion.
        // INSUFFICIENT_EVIDENCE is different: historical references may be listed as the material
        // that was available without promoting them to a current observation.
        if (report.verdict() != DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE) {
            for (var observation : report.observations()) {
                if (observation.evidenceIds().stream()
                        .noneMatch(id -> observationQuery(snapshot.get(id))))
                    throw new BusinessException(
                            "REPORT_OBSERVATION_REFERENCE_INVALID",
                            "关键观测必须引用当前运行的观测查询；历史知识参考不能充当当前观测",
                            HttpStatus.UNPROCESSABLE_ENTITY);
            }
        }
    }
}
