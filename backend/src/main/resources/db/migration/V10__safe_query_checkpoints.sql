ALTER TABLE diagnosis_task ADD COLUMN resume_from uuid;
ALTER TABLE diagnosis_task ADD COLUMN checkpoint_used uuid;

-- Only completed, explicitly classified read-only observation queries enter this ledger.
-- The payload retains service/trace provenance, not a model conversation or approval.
CREATE TABLE agent_query_checkpoint (
  evidence_id uuid PRIMARY KEY REFERENCES agent_evidence(id),
  task_id uuid NOT NULL REFERENCES diagnosis_task(id),
  run_id uuid NOT NULL,
  payload text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX agent_query_checkpoint_run ON agent_query_checkpoint(task_id,run_id,created_at,evidence_id);
