ALTER TABLE diagnosis_task ADD COLUMN completed_run UUID;
CREATE TABLE agent_event (
    id BIGSERIAL PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES diagnosis_task(id),
    run_id UUID NOT NULL,
    type VARCHAR(40) NOT NULL,
    summary TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX agent_event_task_cursor ON agent_event(task_id,id);
CREATE TABLE agent_evidence (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES diagnosis_task(id),
    run_id UUID NOT NULL,
    source VARCHAR(128) NOT NULL,
    content TEXT NOT NULL,
    has_observations BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX agent_evidence_run ON agent_evidence(task_id,run_id);
CREATE TABLE agent_report (
    run_id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES diagnosis_task(id),
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE agent_configuration (
    id INTEGER PRIMARY KEY CHECK (id=1),
    content TEXT NOT NULL
);
