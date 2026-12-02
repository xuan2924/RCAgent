-- [reserved: 18] durable retry schedule for append-only recovery verdicts.
-- A job is mutable coordination state; every re-check still appends an immutable recovery_verification row.
CREATE TABLE recovery_verification_job (
    request_id uuid PRIMARY KEY REFERENCES remediation_request(id),
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    next_check_at timestamptz NOT NULL,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    lock_token uuid,
    lock_until timestamptz,
    last_verdict varchar(32),
    completed_at timestamptz,
    CONSTRAINT recovery_verification_job_verdict
        CHECK (last_verdict IS NULL OR last_verdict IN ('SIMULATED_RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA'))
);
CREATE INDEX recovery_verification_job_ready
    ON recovery_verification_job(next_check_at) WHERE completed_at IS NULL;
