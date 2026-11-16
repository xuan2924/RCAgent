CREATE TABLE agent_child (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES diagnosis_task(id),
    run_id UUID NOT NULL,
    role VARCHAR(16) NOT NULL CHECK(role IN ('LOGS','METRICS','TRACES')),
    goal TEXT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK(status IN ('RUNNING','COMPLETED','FAILED')),
    report TEXT,
    failure VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    completed_at TIMESTAMPTZ,
    UNIQUE(task_id,run_id,role)
);
CREATE INDEX agent_child_task ON agent_child(task_id,created_at);
