package io.rcagent.agent;

import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** Audit-only operations: a model receipt cannot publish a report, evidence or change a lease. */
@Mapper
public interface InvocationLedger {
    record Row(UUID invocationId,UUID taskId,UUID runId,String actorRole,UUID childId,int roundNo,String mode,String state,
               Integer inputTokens,Integer outputTokens,Integer totalTokens,String finishReason,Long latencyMs,Instant startedAt,Instant finishedAt) {}
    @Insert("INSERT INTO agent_model_invocation(invocation_id,task_id,run_id,actor_role,child_id,round_no,mode,state,started_at) VALUES(#{id},#{task},#{run},#{role},#{child},#{round},#{mode},'STARTED',clock_timestamp())")
    void start(UUID id,UUID task,UUID run,String role,UUID child,int round,String mode);
    @Update("UPDATE agent_model_invocation SET state=#{state}, input_tokens=#{usage.inputTokens},output_tokens=#{usage.outputTokens},total_tokens=#{usage.totalTokens},finish_reason=left(#{usage.finishReason},64),latency_ms=#{ms},finished_at=clock_timestamp() WHERE invocation_id=#{id} AND state='STARTED'")
    int finish(UUID id,String state,DiagnosticModel.Usage usage,long ms);
    @Insert("INSERT INTO agent_run_manifest(run_id,task_id,input_digest,manifest_json,created_at) SELECT #{run},id,input_digest,#{manifest},clock_timestamp() FROM diagnosis_task WHERE id=#{task}")
    void manifest(UUID task,UUID run,String manifest);
    @Select("SELECT invocation_id,task_id,run_id,actor_role,child_id,round_no,mode,state,input_tokens,output_tokens,total_tokens,finish_reason,latency_ms,started_at,finished_at FROM agent_model_invocation WHERE task_id=#{task} AND run_id=#{run} ORDER BY started_at,invocation_id")
    List<Row> list(UUID task,UUID run);
}
