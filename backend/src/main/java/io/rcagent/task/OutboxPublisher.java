package io.rcagent.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class OutboxPublisher {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxStore store;
    private final TaskNotification notification;

    public OutboxPublisher(OutboxStore store, TaskNotification notification) {
        this.store = store;
        this.notification = notification;
    }

    @Scheduled(fixedDelayString = "${rcagent.scheduling.publish-delay-ms:2000}")
    public void publish() {
        UUID token = UUID.randomUUID();
        var sent = new ArrayList<UUID>();
        var retry = new ArrayList<UUID>();
        for (var event : store.claim(token)) {
            try {
                notification.send(event.taskId());
                sent.add(event.id());
            } catch (Exception failure) {
                LOG.warn(
                        "Outbox {} publish uncertain ({})",
                        event.id(),
                        failure.getClass().getSimpleName());
                retry.add(event.id());
            }
        }
        if (!sent.isEmpty()) store.sent(sent, token);
        if (!retry.isEmpty()) store.retry(retry, token);
    }
}
