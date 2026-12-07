package io.rcagent.agent.store;

import io.rcagent.agent.model.DiagnosticModel;
import java.time.Instant;
import java.util.*;
import org.apache.ibatis.annotations.*;

/** Audit-only operations: a receipt cannot publish a report, evidence or change a lease. */
@Mapper
public interface InvocationLedger {
    record Row(UUID invocationId,UUID taskId,UUID runId,int roundNo,String mode,String state,
               String model,Integer inputTokens,Integer outputTokens,Integer totalTokens,String finishReason,Long latencyMs,Instant startedAt,Instant finishedAt) {}
    @Insert("""
        INSERT INTO agent_model_invocation(invocation_id,task_id,run_id,round_no,mode,state,started_at)
        SELECT #{id},#{task},#{run},#{round},#{mode},'STARTED',clock_timestamp()
        WHERE EXISTS (
          SELECT 1 FROM diagnosis_task WHERE id=#{task} AND lease_token=#{run} AND status='RUNNING'
            AND lease_until>clock_timestamp()
            AND started_at>clock_timestamp() - (
              (SELECT (content->>'timeoutSeconds')::int FROM runtime_config
               WHERE version=diagnosis_task.config_version) * interval '1 second'))
        """)
    int start(UUID id,UUID task,UUID run,int round,String mode);
    @Update("""
        UPDATE agent_model_invocation SET state=#{state}, model=left(#{model,jdbcType=VARCHAR},128), input_tokens=#{usage.inputTokens},output_tokens=#{usage.outputTokens},total_tokens=#{usage.totalTokens},finish_reason=left(#{usage.finishReason},64),latency_ms=#{ms},finished_at=clock_timestamp()
        WHERE invocation_id=#{id} AND state='STARTED'
          AND EXISTS (
            SELECT 1 FROM diagnosis_task t
            WHERE t.id=agent_model_invocation.task_id AND t.lease_token=agent_model_invocation.run_id
              AND t.status='RUNNING' AND t.lease_until>clock_timestamp()
              AND t.started_at>clock_timestamp() - (
                (SELECT (content->>'timeoutSeconds')::int FROM runtime_config
                 WHERE version=t.config_version) * interval '1 second'))
        """)
    int finish(UUID id,String state,DiagnosticModel.Usage usage,long ms,String model);
    @Insert("""
        INSERT INTO agent_run_manifest(run_id,task_id,input_digest,manifest_json,created_at)
        SELECT #{run},id,input_digest,#{manifest},clock_timestamp() FROM diagnosis_task
        WHERE id=#{task} AND lease_token=#{run} AND status='RUNNING'
          AND lease_until>clock_timestamp()
          AND started_at>clock_timestamp() - (
            (SELECT (content->>'timeoutSeconds')::int FROM runtime_config
             WHERE version=diagnosis_task.config_version) * interval '1 second')
        """)
    int manifest(UUID task,UUID run,String manifest);
    @Select("SELECT invocation_id,task_id,run_id,round_no,mode,state,model,input_tokens,output_tokens,total_tokens,finish_reason,latency_ms,started_at,finished_at FROM agent_model_invocation WHERE task_id=#{task} AND run_id=#{run} ORDER BY started_at,invocation_id")
    List<Row> list(UUID task,UUID run);
}
