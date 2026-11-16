-- Durable idempotency for explicit administrator-paid generation only. No background replay.
CREATE TABLE embedding_request (
    request_id uuid PRIMARY KEY,
    configuration_version bigint NOT NULL,
    state varchar(32) NOT NULL CHECK (state IN ('PROCESSING','READY','STALE','FAILED','NO_PENDING','RETRY_REQUIRED')),
    entry_id uuid,
    lease_until timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- At most one uncertain execution across configuration generations.
CREATE UNIQUE INDEX embedding_request_one_processing ON embedding_request ((state)) WHERE state='PROCESSING';
