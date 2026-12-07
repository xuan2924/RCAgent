package io.rcagent.alert;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Read-only intake context consumed by diagnostic runs, decoupled from the alert mapper's row type. */
@Service
public class AlertContextQueries {
    public record Context(String eventId, String alertId, String source, String startsAt, String receivedAt, String name,
                          String statusAtIntake, String summary, long upstreamTruncated, String disposition) {}

    private final AlertMapper mapper;

    public AlertContextQueries(AlertMapper mapper) {
        this.mapper = mapper;
    }

    public List<Context> forTask(UUID task) {
        return mapper.taskContext(task).stream()
                .map(row -> new Context(row.eventId(), row.alertId(), row.source(), row.startsAt(), row.receivedAt(),
                        row.name(), row.statusAtIntake(), row.summary(), row.upstreamTruncated(), row.disposition()))
                .toList();
    }
}
