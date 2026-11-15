ALTER TABLE diagnosis_task ADD COLUMN lease_token uuid;
ALTER TABLE diagnosis_task ADD COLUMN lease_until timestamptz;
ALTER TABLE diagnosis_task ADD COLUMN started_at timestamptz;
ALTER TABLE diagnosis_task ADD COLUMN attempts integer NOT NULL DEFAULT 0;
ALTER TABLE diagnosis_task ADD COLUMN replay_safe boolean NOT NULL DEFAULT true;
ALTER TABLE diagnosis_task ADD CONSTRAINT task_status CHECK(status IN ('QUEUED','RUNNING','CANCELLED','FAILED','COMPLETED','WAITING_APPROVAL','NEEDS_ATTENTION'));
CREATE INDEX diagnosis_task_recovery ON diagnosis_task(lease_until) WHERE status='RUNNING';
CREATE TABLE task_outbox (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    available_at timestamptz NOT NULL DEFAULT now(),
    lock_token uuid,
    lock_until timestamptz,
    failures integer NOT NULL DEFAULT 0
);
CREATE INDEX task_outbox_ready ON task_outbox(available_at);
-- Tasks created before this migration were explicitly unexecuted.
INSERT INTO task_outbox(id,task_id) SELECT id,id FROM diagnosis_task WHERE status='QUEUED';
