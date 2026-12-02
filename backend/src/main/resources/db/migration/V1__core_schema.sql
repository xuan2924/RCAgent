-- RCAgent core schema baseline. Replaces historical V1..V24 (one-time cutover, no coexistence).
-- Tables marked [reserved: NN] exist for later tickets; behaviour lands only with that ticket.
-- Tables marked [legacy: NN] are still referenced by code and are removed together with it.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ===== Diagnosis tasks =====
CREATE TABLE diagnosis_task (
    id uuid PRIMARY KEY,
    symptom varchar(4000) NOT NULL,
    service varchar(128) NOT NULL,
    window_start timestamptz NOT NULL,
    window_end timestamptz NOT NULL,
    status varchar(32) NOT NULL DEFAULT 'QUEUED',
    created_by varchar(128) NOT NULL,
    created_at timestamptz NOT NULL,
    failure text,
    lease_token uuid,
    lease_until timestamptz,
    started_at timestamptz,
    attempts integer NOT NULL DEFAULT 0,
    replay_safe boolean NOT NULL DEFAULT true,
    completed_run uuid,
    resume_from uuid,
    checkpoint_used uuid,
    request_id varchar(128),
    request_digest varchar(64),
    input_digest varchar(64),
    input_snapshot text,
    source_type varchar(16) NOT NULL DEFAULT 'MANUAL',
    queue_deadline_at timestamptz,
    config_version bigint,
    CONSTRAINT valid_window CHECK (window_end > window_start AND window_end <= window_start + interval '24 hours'),
    CONSTRAINT task_status CHECK (status IN ('QUEUED','RUNNING','CANCELLED','FAILED','COMPLETED','WAITING_APPROVAL','NEEDS_ATTENTION')),
    CONSTRAINT task_source_type CHECK (source_type IN ('MANUAL','ALERT'))
);
CREATE INDEX diagnosis_task_created ON diagnosis_task(created_at DESC, id DESC);
CREATE INDEX diagnosis_task_recovery ON diagnosis_task(lease_until) WHERE status IN ('RUNNING','WAITING_APPROVAL');
CREATE UNIQUE INDEX diagnosis_task_manual_request_uq ON diagnosis_task(created_by, request_id) WHERE request_id IS NOT NULL;
CREATE INDEX diagnosis_task_queued ON diagnosis_task(created_at ASC, id ASC) WHERE status='QUEUED';
CREATE INDEX diagnosis_task_active_source ON diagnosis_task(source_type) WHERE status IN ('QUEUED','RUNNING','WAITING_APPROVAL');

-- Wake idle workers as soon as a task becomes claimable (new row, or requeued by recovery).
CREATE FUNCTION notify_task_queued() RETURNS trigger AS $$
BEGIN
    PERFORM pg_notify('task_queued', NEW.id::text);
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER diagnosis_task_queued_notify_insert AFTER INSERT ON diagnosis_task
    FOR EACH ROW WHEN (NEW.status = 'QUEUED') EXECUTE FUNCTION notify_task_queued();
CREATE TRIGGER diagnosis_task_queued_notify_update AFTER UPDATE OF status ON diagnosis_task
    FOR EACH ROW WHEN (NEW.status = 'QUEUED' AND OLD.status IS DISTINCT FROM 'QUEUED') EXECUTE FUNCTION notify_task_queued();

-- [reserved: 09] versioned runtime parameters (no free-form prompt)
CREATE TABLE runtime_config (
    version bigint PRIMARY KEY CHECK (version > 0),
    content jsonb NOT NULL,
    created_by varchar(128) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- Version 1 mirrors the shipped defaults (numeric only), so every claim pins a version.
INSERT INTO runtime_config(version, content, created_by)
VALUES (1, '{"leaseSeconds":60,"timeoutSeconds":600,"maxAttempts":3}'::jsonb, 'system:baseline');

-- [legacy: 03] Spring Session JDBC
CREATE TABLE SPRING_SESSION (
    PRIMARY_ID CHAR(36) NOT NULL PRIMARY KEY,
    SESSION_ID CHAR(36) NOT NULL,
    CREATION_TIME BIGINT NOT NULL,
    LAST_ACCESS_TIME BIGINT NOT NULL,
    MAX_INACTIVE_INTERVAL INT NOT NULL,
    EXPIRY_TIME BIGINT NOT NULL,
    PRINCIPAL_NAME VARCHAR(100)
);
CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);
CREATE TABLE SPRING_SESSION_ATTRIBUTES (
    SESSION_PRIMARY_ID CHAR(36) NOT NULL REFERENCES SPRING_SESSION(PRIMARY_ID) ON DELETE CASCADE,
    ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
    ATTRIBUTE_BYTES BYTEA NOT NULL,
    PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME)
);

-- ===== Business domain and CI alias [reserved: 04] =====
CREATE TABLE domain (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9._-]{0,63}$'),
    name varchar(200) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- One alias maps to exactly one canonical service (alias is the key).
CREATE TABLE service_alias (
    alias varchar(256) PRIMARY KEY,
    source_system varchar(64) NOT NULL,
    canonical_service varchar(128) NOT NULL,
    domain_id varchar(64) NOT NULL REFERENCES domain(id),
    updated_by varchar(128) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX service_alias_canonical ON service_alias(domain_id, canonical_service);

-- ===== Alerts =====
-- [legacy: 10] global ingestion lock
CREATE TABLE alert_ingestion_guard (singleton boolean PRIMARY KEY CHECK (singleton));
INSERT INTO alert_ingestion_guard(singleton) VALUES (true);

CREATE TABLE alert_group (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[0-9a-f]{64}$'),
    source varchar(64) NOT NULL,
    service varchar(128),
    labels text NOT NULL,
    task_id uuid REFERENCES diagnosis_task(id),
    last_task_created_at timestamptz
);
CREATE TABLE alert_record (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[0-9a-f]{64}$'),
    source varchar(64) NOT NULL,
    service varchar(128),
    name varchar(512),
    labels text NOT NULL,
    status varchar(16) NOT NULL,
    -- Unix nanoseconds preserve occurrence identity; timestamptz rounds to microseconds.
    starts_at_nanos bigint NOT NULL CHECK (starts_at_nanos>=0),
    ends_at_nanos bigint,
    task_id uuid REFERENCES diagnosis_task(id),
    created_at timestamptz NOT NULL,
    last_received_at timestamptz NOT NULL,
    CONSTRAINT alert_record_state CHECK (
        (status='FIRING' AND ends_at_nanos IS NULL) OR
        (status='RESOLVED' AND ends_at_nanos IS NOT NULL AND ends_at_nanos>=starts_at_nanos))
);
CREATE INDEX alert_record_page ON alert_record(created_at DESC, id DESC);
CREATE TABLE alert_event (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[0-9a-f]{64}$'),
    alert_id varchar(64) NOT NULL REFERENCES alert_record(id),
    group_id varchar(64) NOT NULL REFERENCES alert_group(id),
    status varchar(16) NOT NULL,
    starts_at_nanos bigint NOT NULL CHECK (starts_at_nanos>=0),
    ends_at_nanos bigint,
    annotations text NOT NULL,
    group_key varchar(4096) NOT NULL,
    receiver varchar(128) NOT NULL,
    first_received_at timestamptz NOT NULL,
    last_received_at timestamptz NOT NULL,
    deliveries bigint NOT NULL DEFAULT 1 CHECK (deliveries>0),
    truncated_alerts bigint NOT NULL DEFAULT 0 CHECK (truncated_alerts>=0),
    CONSTRAINT alert_event_state CHECK (
        (status='FIRING' AND ends_at_nanos IS NULL) OR
        (status='RESOLVED' AND ends_at_nanos IS NOT NULL AND ends_at_nanos>=starts_at_nanos))
);
CREATE INDEX alert_event_page ON alert_event(alert_id, first_received_at DESC, id DESC);
CREATE TABLE task_alert_context (
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    event_id varchar(64) NOT NULL REFERENCES alert_event(id),
    disposition_at_link varchar(32) NOT NULL,
    linked_at timestamptz NOT NULL,
    PRIMARY KEY(task_id, event_id)
);
CREATE INDEX task_alert_context_page ON task_alert_context(task_id, linked_at DESC, event_id DESC);

-- ===== Agent journal =====
CREATE TABLE agent_event (
    id bigserial PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    type varchar(40) NOT NULL,
    summary text NOT NULL,
    invocation_id uuid,
    -- [reserved: 11] (xid, id) cursor; only xid < pg_snapshot_xmin(pg_current_snapshot()) is pushed.
    xid xid8 NOT NULL DEFAULT pg_current_xact_id(),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX agent_event_task_cursor ON agent_event(task_id, id);
CREATE INDEX agent_event_task_xid_cursor ON agent_event(task_id, xid, id);
CREATE TABLE agent_evidence (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    source varchar(128) NOT NULL,
    content text NOT NULL,
    has_observations boolean NOT NULL,
    invocation_id uuid,
    scope_json text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX agent_evidence_run ON agent_evidence(task_id, run_id);
CREATE TABLE agent_report (
    run_id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    content text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE agent_configuration (
    id integer PRIMARY KEY CHECK (id=1),
    content text NOT NULL
);
-- [legacy: 12] multi-role delegation
CREATE TABLE agent_child (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    role varchar(16) NOT NULL CHECK (role IN ('LOGS','METRICS','TRACES')),
    goal text NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('RUNNING','COMPLETED','FAILED')),
    report text,
    failure varchar(128),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    UNIQUE(task_id, run_id, role)
);
CREATE INDEX agent_child_task ON agent_child(task_id, created_at);
-- [legacy: 12] in-run tool approval
CREATE TABLE tool_approval (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    tool varchar(128) NOT NULL,
    parameters text NOT NULL,
    fingerprint varchar(64) NOT NULL,
    state varchar(16) NOT NULL CHECK (state IN ('PENDING','APPROVED','REJECTED','CONSUMED','EXPIRED')),
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL,
    decided_by varchar(128),
    decided_at timestamptz,
    consumed_at timestamptz
);
CREATE INDEX approval_task_run ON tool_approval(task_id, run_id, state);
CREATE TABLE tool_policy (
    id integer PRIMARY KEY CHECK (id=1),
    content text NOT NULL
);
-- [legacy: 13] query evidence recovery path
CREATE TABLE agent_query_checkpoint (
    evidence_id uuid PRIMARY KEY REFERENCES agent_evidence(id),
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    payload text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX agent_query_checkpoint_run ON agent_query_checkpoint(task_id, run_id, created_at, evidence_id);
CREATE TABLE agent_model_invocation (
    invocation_id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    actor_role varchar(32) NOT NULL,
    child_id uuid,
    round_no int NOT NULL,
    mode varchar(24) NOT NULL CHECK (mode IN ('CHAT','REPORT_ONLY')),
    state varchar(24) NOT NULL CHECK (state IN ('STARTED','COMPLETED','FAILED','USAGE_UNKNOWN')),
    input_tokens int, output_tokens int, total_tokens int,
    finish_reason varchar(64), latency_ms bigint,
    started_at timestamptz NOT NULL, finished_at timestamptz
);
CREATE INDEX agent_model_invocation_run ON agent_model_invocation(task_id, run_id, started_at, invocation_id);
CREATE TABLE agent_run_manifest (
    run_id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    input_digest varchar(64),
    manifest_json text NOT NULL,
    created_at timestamptz NOT NULL
);

-- [reserved: 15] human accuracy feedback on a published report
CREATE TABLE report_feedback (
    id uuid PRIMARY KEY,
    run_id uuid NOT NULL REFERENCES agent_report(run_id),
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    accurate boolean NOT NULL,
    actual_root_cause varchar(4000),
    note varchar(4000),
    submitted_by varchar(128) NOT NULL,
    submitted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(run_id, submitted_by)
);

-- [reserved: 05] task-scoped read-only text attachments
CREATE TABLE task_attachment (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    filename varchar(240) NOT NULL,
    media_type varchar(100) NOT NULL CHECK (media_type LIKE 'text/%' OR media_type IN ('application/json','application/x-ndjson')),
    byte_length integer NOT NULL CHECK (byte_length BETWEEN 0 AND 1048576),
    content text NOT NULL,
    uploaded_by varchar(128) NOT NULL,
    uploaded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(task_id, filename)
);

-- [legacy: 05] offline Docker workspace
CREATE TABLE workspace_operation (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL,
    run_id uuid NOT NULL,
    kind varchar(16) NOT NULL CHECK (kind IN ('READ','WRITE','LIST','SHELL')),
    path varchar(240) NOT NULL,
    request text NOT NULL,
    state varchar(24) NOT NULL DEFAULT 'PREPARED' CHECK (state IN ('PREPARED','EXECUTING','COMPLETED','UNCERTAIN')),
    container_name varchar(100),
    container_id varchar(128),
    cleanup_state varchar(24) NOT NULL DEFAULT 'NOT_ALLOCATED' CHECK (cleanup_state IN ('NOT_ALLOCATED','PENDING','CLEANED')),
    result text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    cleanup_attempted_at timestamptz,
    creation_started boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX workspace_one_inflight ON workspace_operation(task_id) WHERE state IN ('PREPARED','EXECUTING','UNCERTAIN');
CREATE INDEX workspace_operation_run ON workspace_operation(task_id, run_id, created_at);
CREATE TABLE workspace_session (
    run_id uuid PRIMARY KEY,
    task_id uuid NOT NULL,
    state varchar(24) NOT NULL DEFAULT 'ALLOCATING' CHECK (state IN ('ALLOCATING','READY','CLEANUP_PENDING','CLEANED')),
    anchor_name varchar(100) NOT NULL,
    anchor_id varchar(128),
    materials_volume varchar(150) NOT NULL,
    artifacts_volume varchar(150) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT clock_timestamp()+interval '620 seconds',
    cleanup_attempted_at timestamptz
);
CREATE INDEX workspace_session_cleanup ON workspace_session(state, expires_at);
CREATE TABLE workspace_material (
    task_id uuid NOT NULL,
    path varchar(240) NOT NULL,
    content_base64 text NOT NULL,
    byte_length integer NOT NULL CHECK (byte_length BETWEEN 0 AND 65536),
    actor varchar(200) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(task_id, path)
);

-- ===== Knowledge =====
CREATE TABLE knowledge_entry (
    id uuid PRIMARY KEY,
    title varchar(200) NOT NULL,
    content text NOT NULL,
    source varchar(1000) NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    report_task uuid REFERENCES diagnosis_task(id),
    report_run uuid,
    created_by varchar(128) NOT NULL,
    updated_by varchar(128) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(report_task, report_run),
    CHECK ((report_task IS NULL) = (report_run IS NULL))
);
CREATE INDEX knowledge_recent ON knowledge_entry(updated_at DESC, id DESC);
-- [reserved: 16] Chinese keyword retrieval
CREATE INDEX knowledge_entry_trgm ON knowledge_entry USING gin ((title || ' ' || content) gin_trgm_ops);
CREATE TABLE knowledge_audit (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    entry_id uuid NOT NULL,
    version bigint NOT NULL,
    action varchar(16) NOT NULL CHECK (action IN ('IMPORT','UPDATE','DELETE','REPORT_IMPORT')),
    actor varchar(128) NOT NULL,
    source varchar(1000) NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX knowledge_audit_entry ON knowledge_audit(entry_id, occurred_at);
CREATE TABLE embedding_configuration (
    id integer PRIMARY KEY CHECK (id=1),
    version bigint NOT NULL DEFAULT 1,
    enabled boolean NOT NULL DEFAULT false,
    model varchar(128) NOT NULL DEFAULT 'text-embedding-3-small',
    dimensions integer NOT NULL DEFAULT 1536 CHECK (dimensions = 1536),
    minimum_score double precision NOT NULL DEFAULT 0.2 CHECK (minimum_score BETWEEN -1 AND 1),
    provider_identity varchar(64) NOT NULL DEFAULT '',
    updated_by text NOT NULL DEFAULT 'deployment',
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
INSERT INTO embedding_configuration(id) VALUES (1);
-- Only published current-version vectors are stored; absence means pending.
CREATE TABLE knowledge_vector (
    entry_id uuid PRIMARY KEY REFERENCES knowledge_entry(id) ON DELETE CASCADE,
    entry_version bigint NOT NULL,
    configuration_version bigint NOT NULL,
    embedding vector(1536) NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- [reserved: 16] approximate nearest neighbour
CREATE INDEX knowledge_vector_hnsw ON knowledge_vector USING hnsw (embedding vector_cosine_ops);
CREATE FUNCTION invalidate_knowledge_vector() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM knowledge_vector WHERE entry_id = OLD.id;
    RETURN OLD;
END;
$$;
CREATE TRIGGER knowledge_vector_invalidation AFTER UPDATE OR DELETE ON knowledge_entry
FOR EACH ROW EXECUTE FUNCTION invalidate_knowledge_vector();
CREATE TABLE embedding_audit (
    id bigserial PRIMARY KEY,
    configuration_version bigint NOT NULL,
    action varchar(32) NOT NULL,
    actor text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- [legacy: 16] manual per-entry generation ledger
CREATE TABLE embedding_request (
    request_id uuid PRIMARY KEY,
    configuration_version bigint NOT NULL,
    state varchar(32) NOT NULL CHECK (state IN ('RUNNING','READY','FAILED','STALE','NO_PENDING','UNCERTAIN')),
    entry_id uuid,
    entry_version bigint,
    actor text NOT NULL,
    error_code varchar(64),
    retry_released boolean NOT NULL DEFAULT false,
    started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    finished_at timestamptz
);
CREATE UNIQUE INDEX embedding_request_one_running ON embedding_request ((state)) WHERE state = 'RUNNING';
CREATE INDEX embedding_request_failed_candidate ON embedding_request(configuration_version, entry_id, entry_version)
    WHERE state='FAILED' AND NOT retry_released;

-- ===== Remediation =====
-- [legacy: 17] simulated remediation; Mock-only CHECKs removed, action/target are validated by the application.
CREATE TABLE simulated_remediation (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL,
    action varchar(32) NOT NULL,
    target varchar(128) NOT NULL,
    source_epoch uuid NOT NULL,
    expected_revision bigint NOT NULL CHECK (expected_revision>=0),
    state varchar(16) NOT NULL CHECK (state IN ('EXECUTING','APPLIED','REJECTED','UNCERTAIN')),
    actor varchar(128) NOT NULL,
    confirmed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    deadline_at timestamptz NOT NULL DEFAULT clock_timestamp()+interval '30 seconds',
    completed_at timestamptz,
    receipt text,
    failure varchar(64)
);
CREATE INDEX simulated_remediation_task ON simulated_remediation(task_id, confirmed_at DESC);
CREATE UNIQUE INDEX simulated_remediation_source ON simulated_remediation(source_epoch, expected_revision)
    WHERE state IN ('EXECUTING','APPLIED','UNCERTAIN');
-- [legacy: 18] single-verdict verification
CREATE TABLE simulated_verification (
    action_id uuid PRIMARY KEY REFERENCES simulated_remediation(id),
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    source_epoch uuid NOT NULL,
    revision bigint NOT NULL,
    window_start timestamptz NOT NULL,
    window_end timestamptz NOT NULL,
    evaluate_after timestamptz NOT NULL,
    criteria text NOT NULL,
    state varchar(16) NOT NULL DEFAULT 'WAITING' CHECK (state IN ('WAITING','CHECKING','COMPLETE')),
    claim_token uuid,
    claim_until timestamptz,
    verdict varchar(32) CHECK (verdict IN ('SIMULATED_RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA')),
    reason varchar(100),
    observations text,
    checked_at timestamptz,
    CHECK (window_start < window_end AND window_end <= evaluate_after)
);
CREATE INDEX simulated_verification_pending ON simulated_verification(state, evaluate_after);

-- [reserved: 17] asynchronous two-person approval, fingerprint-bound, one-shot CAS consume
CREATE TABLE remediation_request (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    run_id uuid NOT NULL REFERENCES agent_report(run_id),
    action varchar(64) NOT NULL,
    parameters jsonb NOT NULL,
    fingerprint char(64) NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    state varchar(16) NOT NULL DEFAULT 'PENDING'
        CHECK (state IN ('PENDING','APPROVED','REJECTED','EXPIRED','CONSUMED','DISPATCHED','UNCERTAIN','FAILED')),
    version bigint NOT NULL DEFAULT 0,
    requested_by varchar(128) NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    decided_by varchar(128),
    decided_at timestamptz,
    deadline_at timestamptz NOT NULL,
    consumed_at timestamptz,
    receipt text,
    failure varchar(128),
    CONSTRAINT remediation_request_four_eyes CHECK (decided_by IS NULL OR decided_by <> requested_by),
    CONSTRAINT remediation_request_deadline CHECK (deadline_at > requested_at)
);
CREATE INDEX remediation_request_task ON remediation_request(task_id, requested_at DESC);
CREATE INDEX remediation_request_pending ON remediation_request(deadline_at) WHERE state IN ('PENDING','APPROVED');

-- [reserved: 18] append-only versioned recovery verdicts
CREATE TABLE recovery_verification (
    request_id uuid NOT NULL REFERENCES remediation_request(id),
    version integer NOT NULL CHECK (version > 0),
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    rule_key varchar(128) NOT NULL,
    window_start timestamptz NOT NULL,
    window_end timestamptz NOT NULL,
    verdict varchar(32) NOT NULL CHECK (verdict IN ('SIMULATED_RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA')),
    reason varchar(200),
    observations jsonb NOT NULL,
    checked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(request_id, version),
    CHECK (window_start < window_end)
);

-- [reserved: 19] transactional outbox for outbound callbacks
CREATE TABLE outbound_event (
    event_id uuid PRIMARY KEY,
    aggregate_type varchar(64) NOT NULL,
    aggregate_id varchar(128) NOT NULL,
    event_type varchar(64) NOT NULL,
    payload jsonb NOT NULL,
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','DELIVERING','DELIVERED','DEAD')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    lock_token uuid,
    lock_until timestamptz,
    last_error varchar(512),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    delivered_at timestamptz
);
CREATE INDEX outbound_event_ready ON outbound_event(next_attempt_at) WHERE state IN ('PENDING','DELIVERING');
CREATE INDEX outbound_event_dead ON outbound_event(created_at DESC) WHERE state='DEAD';
