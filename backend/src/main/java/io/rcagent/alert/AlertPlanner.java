package io.rcagent.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.task.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * {@link #plan} derives archive rows and candidate tasks from the locked intake snapshot. {@link #link} runs inside the
 * task transaction and re-decides each candidate against its group's locked task: an open task created less than the
 * cooldown ago only gains context links, otherwise the candidate is created. Neither ever changes a prior task's input
 * snapshot or priority. A zero cooldown never links.
 */
public final class AlertPlanner {
    private final AlertTaskPolicy policy;
    private final Duration window;
    private final Duration cooldown;
    private final Supplier<UUID> ids;
    /** No cross-request merging: cooldown 0. */
    public AlertPlanner(AlertTaskPolicy policy, Duration window, Supplier<UUID> ids) {
        this(policy, window, Duration.ZERO, ids);
    }
    public AlertPlanner(AlertTaskPolicy policy, Duration window, Duration cooldown, Supplier<UUID> ids) {
        if (window == null || window.compareTo(Duration.ofMinutes(1)) < 0 || window.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Alert diagnosis window must be 1 minute–24 hours");
        if (cooldown == null || cooldown.isNegative() || cooldown.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Alert cooldown must be 0–24 hours");
        this.policy=policy; this.window=window; this.cooldown=cooldown; this.ids=ids;
    }
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Most urgent rank among a packet's events. An explicit {@code annotations.priority} (P0..P4) wins; otherwise the
     * Prometheus standard {@code labels.severity} is mapped; with neither signal the normal rank 3 applies.
     */
    static int rank(List<AlertNormalizer.Notice> notices) {
        if (notices.isEmpty()) return 3;
        int best = Integer.MAX_VALUE;
        for (var notice : notices) best = Math.min(best, rank(notice));
        return best;
    }
    private static int rank(AlertNormalizer.Notice notice) {
        Integer priority = priorityRank(field(notice.annotations(), "priority"));
        if (priority != null) return priority;
        Integer severity = severityRank(field(notice.labels(), "severity"));
        return severity != null ? severity : 3;
    }
    private static String field(String json, String name) {
        try {
            return JSON.readTree(json).path(name).asText("").strip();
        } catch (JsonProcessingException invalid) {
            return "";
        }
    }
    private static Integer priorityRank(String value) {
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "P0" -> 1; case "P1" -> 2; case "P2" -> 3; case "P3" -> 4; case "P4" -> 5; default -> null; };
    }
    private static Integer severityRank(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "critical", "fatal", "sev1" -> 1;
            case "error", "high", "sev2" -> 2;
            case "warning", "warn", "sev3" -> 3;
            case "info", "low", "sev4" -> 4;
            default -> null; };
    }
    private static String sourceType(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9._:-]{1,64}"))
            throw new IllegalArgumentException("Invalid alert source type");
        return value;
    }
    public AlertPlan plan(AlertNormalizer.Batch batch, AlertPlan.Snapshot snapshot, Instant receivedAt) {
        return plan(batch, snapshot, receivedAt, "alertmanager");
    }
    public AlertPlan plan(AlertNormalizer.Batch batch, AlertPlan.Snapshot snapshot, Instant receivedAt, String sourceType) {
        String adapter = sourceType(sourceType);
        var archives = new LinkedHashMap<String,AlertRows.Archive>();
        var groups = new LinkedHashMap<String,AlertRows.Group>();
        var original = new HashMap<String,AlertRows.Archive>();
        snapshot.alerts().forEach(a -> original.put(a.id(),a));
        var previousGroups = new HashMap<String,AlertRows.Group>();
        snapshot.groups().forEach(g -> previousGroups.put(g.id(),g));
        // Fold before allocating: a resolution or a newer occurrence in this delivery dominates stale firings.
        for (var n:batch.notices()) {
            if (snapshot.knownEvents().contains(n.key())) continue;
            var old=archives.getOrDefault(n.alertId(),original.get(n.alertId()));
            var current=AlertLifecycle.advance(old==null?null:old.occurrence(),n.occurrence()).current();
            var s=n.scope();
            archives.put(n.alertId(),new AlertRows.Archive(n.alertId(),s.source(),s.service(),n.name(),n.labels(),current.status().name(),
                    current.startsAt(),current.endsAt(),old==null?null:old.taskId(),old==null?receivedAt:old.createdAt(),receivedAt));
            groups.putIfAbsent(s.id(),previousGroups.getOrDefault(s.id(),new AlertRows.Group(s.id(),s.source(),s.service(),s.labels(),null,null)));
        }
        var allocated=new HashSet<String>();
        var packets=new LinkedHashMap<String,List<AlertNormalizer.Notice>>();
        var items=new LinkedHashMap<String,AlertPlan.Item>();
        var events=new ArrayList<AlertRows.Event>();
        int duplicates=batch.duplicatesInRequest();
        for (var n:batch.notices()) {
            var archive=archives.getOrDefault(n.alertId(),original.get(n.alertId()));
            var lifecycle=AlertLifecycle.advance(archive.occurrence(),n.occurrence());
            var prior=original.get(n.alertId());
            boolean same=allocated.contains(n.alertId()) || prior!=null && prior.startsAt().equals(n.occurrence().startsAt());
            boolean novel=!snapshot.knownEvents().contains(n.key());
            if (!novel) duplicates++;
            var action=policy.decide(n.scope().service(),lifecycle,novel,same);
            if (action==AlertTaskPolicy.Action.CREATE) {
                allocated.add(n.alertId());
                packets.computeIfAbsent(n.scope().id(),ignored -> new ArrayList<>()).add(n);
            }
            items.put(n.key(),new AlertPlan.Item(n.key(),n.alertId(),n.scope().id(),action,lifecycle.disposition(),null));
            var occ=n.occurrence(); var d=n.delivery();
            events.add(new AlertRows.Event(n.key(),n.alertId(),n.scope().id(),occ.status().name(),occ.startsAt(),occ.endsAt(),n.annotations(),
                    d.groupKey(),d.receiver(),receivedAt,receivedAt,batch.deliveries(n.key()),d.truncatedAlerts(),null));
        }
        var tasks=new ArrayList<TaskInputSnapshot>();
        var contexts=new ArrayList<AlertRows.Context>();
        for (var notices:packets.values()) for (int i=0;i<notices.size();i+=8) {
            var packet=notices.subList(i,Math.min(i+8,notices.size())); var first=packet.getFirst(); var s=first.scope();
            var task=new TaskView(ids.get(),adapter+" firing: "+Objects.toString(first.name(),"未命名告警")+"；详见受理快照",s.service(),
                    receivedAt.minus(window),receivedAt,TaskStatus.QUEUED.name(),"system:"+adapter+":"+s.source(),receivedAt,null);
            var sources=new ArrayList<TaskInputSnapshot.Event>();
            for (var n:packet) {
                var item=items.get(n.key());
                items.put(n.key(),new AlertPlan.Item(item.eventId(),item.alertId(),item.groupId(),item.action(),item.disposition(),task.id()));
                contexts.add(new AlertRows.Context(task.id(),n.key(),item.disposition().name(),receivedAt));
                sources.add(TaskInputSnapshot.Event.of(n.key(),n.alertId(),s.source(),n.name(),n.occurrence().status().name(),n.occurrence().startsAt().toString(),
                        n.annotations(),receivedAt.toString(),n.delivery().truncatedAlerts()));
                var a=archives.get(n.alertId());
                archives.put(a.id(),new AlertRows.Archive(a.id(),a.source(),a.service(),a.name(),a.labels(),a.status(),a.startsAt(),a.endsAt(),task.id(),a.createdAt(),a.lastReceivedAt()));
            }
            groups.put(s.id(),new AlertRows.Group(s.id(),s.source(),s.service(),s.labels(),task.id(),receivedAt));
            tasks.add(TaskInputSnapshot.capture(task,sources,rank(packet)));
        }
        var receiptItems=new ArrayList<>(items.values());
        for (String key:batch.repeats()) {
            var item=items.get(key);
            receiptItems.add(new AlertPlan.Item(key,item.alertId(),item.groupId(),AlertTaskPolicy.Action.DUPLICATE,item.disposition(),null));
        }
        return new AlertPlan(List.copyOf(archives.values()),List.copyOf(groups.values()),events,contexts,tasks,
                new AlertPlan.Receipt("POSTGRES_COMMITTED",receiptItems.size(),duplicates,tasks.size(),receiptItems));
    }

    /**
     * Task transaction, after the targets are locked: every candidate of a group whose task is still open
     * ({@link TaskStatus#canReceiveAlertContext()}) and was created less than the cooldown before {@code receivedAt}
     * is dropped, and its events are linked to that task instead. The linked task's snapshot, priority and the group's
     * {@code last_task_created_at} stay unchanged, so a storm never extends its own window.
     */
    public AlertPlan link(AlertPlan plan, AlertPlan.Targets targets, Instant receivedAt) {
        if (cooldown.isZero() || plan.tasks().isEmpty()) return plan;
        var open = new HashSet<UUID>();
        for (var t : targets.tasks()) if (TaskStatus.fromWire(t.status()).canReceiveAlertContext()) open.add(t.id());
        var joinable = new HashMap<String, AlertRows.Group>();
        for (var g : targets.groups()) {
            if (g.taskId() != null && g.lastTaskCreatedAt() != null && open.contains(g.taskId())
                    && receivedAt.isBefore(g.lastTaskCreatedAt().plus(cooldown))) joinable.put(g.id(), g);
        }
        var redirect = new HashMap<UUID, UUID>();
        for (var item : plan.receipt().items()) {
            var g = joinable.get(item.groupId());
            if (item.taskId() != null && g != null) redirect.put(item.taskId(), g.taskId());
        }
        if (redirect.isEmpty()) return plan;
        var tasks = plan.tasks().stream().filter(t -> !redirect.containsKey(t.task().id())).toList();
        var contexts = plan.contexts().stream().map(c -> redirect.containsKey(c.taskId())
                ? new AlertRows.Context(redirect.get(c.taskId()), c.eventId(), c.dispositionAtLink(), c.linkedAt()) : c).toList();
        var alerts = plan.alerts().stream().map(a -> a.taskId() != null && redirect.containsKey(a.taskId())
                ? new AlertRows.Archive(a.id(), a.source(), a.service(), a.name(), a.labels(), a.status(), a.startsAt(), a.endsAt(),
                        redirect.get(a.taskId()), a.createdAt(), a.lastReceivedAt()) : a).toList();
        var groups = plan.groups().stream().map(g -> joinable.getOrDefault(g.id(), g)).toList();
        var items = plan.receipt().items().stream().map(i -> i.taskId() != null && redirect.containsKey(i.taskId())
                ? new AlertPlan.Item(i.eventId(), i.alertId(), i.groupId(), AlertTaskPolicy.Action.LINK_EXISTING, i.disposition(),
                        redirect.get(i.taskId())) : i).toList();
        var r = plan.receipt();
        return new AlertPlan(alerts, groups, plan.events(), contexts, tasks,
                new AlertPlan.Receipt(r.confirmation(), r.received(), r.duplicateEvents(), tasks.size(), items));
    }
}
