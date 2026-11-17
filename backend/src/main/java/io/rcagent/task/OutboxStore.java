package io.rcagent.task;

import java.util.*;

public interface OutboxStore {
    List<OutboxEntry> claim(UUID token);

    void sent(List<UUID> ids, UUID token);

    void retry(List<UUID> ids, UUID token);
}
