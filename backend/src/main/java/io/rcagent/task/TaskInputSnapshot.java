package io.rcagent.task;

import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** The digest covers exactly the UTF-8 bytes persisted as input_snapshot. */
public record TaskInputSnapshot(TaskView task, String snapshot, String digest, int priority) {
    /** Lower is more urgent; 3 is the normal rank. */
    public TaskInputSnapshot(TaskView task, String snapshot, String digest) { this(task, snapshot, digest, 3); }
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    public record Event(String eventId,String alertId,String source,String name,String statusAtIntake,String startsAt,
                        JsonNode annotations,String receivedAt,long upstreamTruncated) {
        public static Event of(String id,String alertId,String source,String name,String status,String starts,String annotations,String received,long truncated) {
            try { return new Event(id,alertId,source,name,status,starts,JSON.readTree(annotations),received,truncated); }
            catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Invalid normalized annotations",e); }
        }
    }
    public static TaskInputSnapshot capture(TaskView task,List<Event> events) { return capture(task,events,3); }
    public static TaskInputSnapshot capture(TaskView task,List<Event> events,int priority) {
        try {
            String snapshot=JSON.writeValueAsString(Map.of("service",task.service(),"symptom",task.symptom(),"start",task.start().toString(),
                    "end",task.end().toString(),"events",events));
            return new TaskInputSnapshot(task,snapshot,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(snapshot.getBytes(StandardCharsets.UTF_8))),priority);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
