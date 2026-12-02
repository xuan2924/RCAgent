package io.rcagent.alert;

import io.rcagent.task.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Plans immutable inputs under the alert ingestion guard, never reads or changes prior tasks. */
public final class AlertPlanner {
    private final AlertTaskPolicy policy;
    private final Duration window;
    private final Supplier<UUID> ids;
    public AlertPlanner(AlertTaskPolicy policy, Duration window, Supplier<UUID> ids) {
        if (window == null || window.compareTo(Duration.ofMinutes(1)) < 0 || window.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Alert diagnosis window must be 1 minute–24 hours");
        this.policy=policy; this.window=window; this.ids=ids;
    }
    /** Most urgent rank among a packet's events: P0/P1 -> 1/2, P2 or unknown -> 3, P3 -> 4. */
    static int rank(List<TaskInputSnapshot.Event> events) {
        int best = 3;
        for (var e : events) {
            int r = switch (e.annotations().path("priority").asText("").toUpperCase(Locale.ROOT)) {
                case "P0" -> 1; case "P1" -> 2; case "P3" -> 4; default -> 3; };
            best = Math.min(best, r);
        }
        return best;
    }
    public AlertPlan plan(AlertNormalizer.Batch batch, AlertPlan.Snapshot snapshot, Instant receivedAt) {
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
            var task=new TaskView(ids.get(),"Alertmanager firing: "+Objects.toString(first.name(),"未命名告警")+"；详见受理快照",s.service(),
                    receivedAt.minus(window),receivedAt,TaskStatus.QUEUED.name(),"system:alertmanager:"+s.source(),receivedAt,null);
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
            tasks.add(TaskInputSnapshot.capture(task,sources,rank(sources)));
        }
        var receiptItems=new ArrayList<>(items.values());
        for (String key:batch.repeats()) {
            var item=items.get(key);
            receiptItems.add(new AlertPlan.Item(key,item.alertId(),item.groupId(),AlertTaskPolicy.Action.DUPLICATE,item.disposition(),null));
        }
        return new AlertPlan(List.copyOf(archives.values()),List.copyOf(groups.values()),events,contexts,tasks,
                new AlertPlan.Receipt("POSTGRES_COMMITTED",receiptItems.size(),duplicates,tasks.size(),receiptItems));
    }
}
