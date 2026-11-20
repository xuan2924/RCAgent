package io.rcagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** Only structured observations, UUID fingerprints and numeric measurements may leave the harness. */
final class FaultMatrixReport {
    enum Window { LOST_RESPONSE, ALERT_PUBLISH, CHECKPOINT_RECLAIM, STALE_WORKER, HIDDEN_DRAFT, CANCEL_COMPLETE, LATE_USAGE, LOST_WAKE, OFFSET_REPLAY, WRONG_ACTION, MISSING_SAMPLES }
    record Step(String state,String task,String token,long measurement) {}
    record Trial(Window window,int iteration,List<Step> steps) {}
    final List<Trial> trials=new ArrayList<>();
    static String sha(byte[] bytes) { try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new AssertionError(e);} }
    static String fingerprint(UUID id) { return id==null?null:sha(id.toString().getBytes(StandardCharsets.UTF_8)).substring(0,24); }
    static Step observed(String state, UUID task, UUID token,long count) {
        if(!state.matches("[A-Z_]{2,40}")) throw new IllegalArgumentException("Invalid state label");
        return new Step(state,fingerprint(task),fingerprint(token),count);
    }
    Path finish(Path parent,String head,boolean dirty,long seed,Map<String,String> images) throws Exception {
        if(!head.matches("[a-f0-9]{40,64}")) throw new IllegalArgumentException("Missing commit identity");
        for(var window:Window.values()) {
            int n=window.ordinal()<9?10:1;
            for(int i=0;i<n;i++){int j=i;if(trials.stream().filter(t->t.window()==window && t.iteration()==j && !t.steps().isEmpty()).count()!=1) throw new IllegalStateException("Incomplete matrix: "+window);}
        }
        Files.createDirectories(parent); Path out=Files.createDirectory(parent.resolve("run-"+UUID.randomUUID()));
        var json=new ObjectMapper().writerWithDefaultPrettyPrinter();
        Files.write(out.resolve("trials.json"),json.writeValueAsBytes(trials));
        Files.write(out.resolve("summary.json"),json.writeValueAsBytes(Map.of("baseCommit",head,"dirtyWorktree",dirty,"seed",seed,"images",images,"completedAt",Instant.now().toString(),"trialCount",trials.size(),"raceThreads",2,"expiryInjection","PostgreSQL wall clock on disposable lease rows")));
        var sums=new StringBuilder(); for(String name:List.of("summary.json","trials.json")) sums.append(sha(Files.readAllBytes(out.resolve(name)))).append("  ").append(name).append('\n');
        Files.writeString(out.resolve("SHA256SUMS"),sums);return out;
    }
}
