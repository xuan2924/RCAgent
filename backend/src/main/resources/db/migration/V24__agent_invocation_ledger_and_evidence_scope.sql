CREATE TABLE agent_model_invocation (
 invocation_id uuid PRIMARY KEY, task_id uuid NOT NULL REFERENCES diagnosis_task(id), run_id uuid NOT NULL,
 actor_role varchar(32) NOT NULL, child_id uuid, round_no int NOT NULL, mode varchar(24) NOT NULL CHECK(mode IN ('CHAT','REPORT_ONLY')),
 state varchar(24) NOT NULL CHECK(state IN ('STARTED','COMPLETED','FAILED','USAGE_UNKNOWN')),
 input_tokens int, output_tokens int, total_tokens int, finish_reason varchar(64), latency_ms bigint,
 started_at timestamptz NOT NULL, finished_at timestamptz
);
CREATE INDEX agent_model_invocation_run ON agent_model_invocation(task_id,run_id,started_at,invocation_id);
CREATE TABLE agent_run_manifest (run_id uuid PRIMARY KEY, task_id uuid NOT NULL REFERENCES diagnosis_task(id), input_digest varchar(64), manifest_json text NOT NULL, created_at timestamptz NOT NULL);
ALTER TABLE agent_evidence ADD COLUMN invocation_id uuid, ADD COLUMN scope_json text;
ALTER TABLE agent_event ADD COLUMN invocation_id uuid;
