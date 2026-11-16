DROP INDEX diagnosis_task_recovery;
CREATE INDEX diagnosis_task_recovery ON diagnosis_task(lease_until) WHERE status IN ('RUNNING','WAITING_APPROVAL');

CREATE TABLE tool_approval (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES diagnosis_task(id),
    run_id UUID NOT NULL,
    tool VARCHAR(128) NOT NULL,
    parameters TEXT NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    state VARCHAR(16) NOT NULL CHECK(state IN ('PENDING','APPROVED','REJECTED','CONSUMED','EXPIRED')),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    decided_by VARCHAR(128),
    decided_at TIMESTAMPTZ,
    consumed_at TIMESTAMPTZ
);
CREATE INDEX approval_task_run ON tool_approval(task_id,run_id,state);
CREATE TABLE tool_policy (
    id INTEGER PRIMARY KEY CHECK(id=1),
    content TEXT NOT NULL
);
