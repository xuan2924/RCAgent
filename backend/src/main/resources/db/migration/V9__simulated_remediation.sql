CREATE TABLE simulated_remediation (
    id uuid PRIMARY KEY, task_id uuid NOT NULL REFERENCES diagnosis_task(id), run_id uuid NOT NULL,
    action varchar(32) NOT NULL CHECK(action='RESTORE_MOCK_OUTPUT'), target varchar(128) NOT NULL CHECK(target='mock-orders'),
    source_epoch uuid NOT NULL, expected_revision bigint NOT NULL CHECK(expected_revision>=0),
    state varchar(16) NOT NULL CHECK(state IN ('EXECUTING','APPLIED','REJECTED','UNCERTAIN')),
    actor varchar(128) NOT NULL, confirmed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    deadline_at timestamptz NOT NULL DEFAULT clock_timestamp()+interval '30 seconds', completed_at timestamptz,
    receipt text, failure varchar(64)
);
CREATE INDEX simulated_remediation_task ON simulated_remediation(task_id,confirmed_at DESC);
-- Prevent a second attempt for a source generation whose prior result may already have changed it.
CREATE UNIQUE INDEX simulated_remediation_source ON simulated_remediation(source_epoch,expected_revision)
WHERE state IN ('EXECUTING','APPLIED','UNCERTAIN');
