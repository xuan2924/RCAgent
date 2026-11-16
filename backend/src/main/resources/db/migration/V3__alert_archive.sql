-- Alert-control traffic only: this row does not serialize telemetry ingestion.
CREATE TABLE alert_ingestion_guard (
    singleton boolean PRIMARY KEY CHECK (singleton)
);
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
    -- Unix nanoseconds preserve Alertmanager occurrence identity; timestamptz rounds to microseconds.
    starts_at_nanos bigint NOT NULL CHECK (starts_at_nanos>=0),
    ends_at_nanos bigint,
    task_id uuid REFERENCES diagnosis_task(id),
    created_at timestamptz NOT NULL,
    last_received_at timestamptz NOT NULL,
    CONSTRAINT alert_record_state CHECK (
        (status='FIRING' AND ends_at_nanos IS NULL) OR
        (status='RESOLVED' AND ends_at_nanos IS NOT NULL AND ends_at_nanos>=starts_at_nanos)
    )
);
CREATE INDEX alert_record_page ON alert_record(created_at DESC,id DESC);

-- One canonical semantic event, with delivery count and the largest reported truncation.
-- Original group/receiver metadata is retained; this is not a raw HTTP delivery journal.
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
        (status='RESOLVED' AND ends_at_nanos IS NOT NULL AND ends_at_nanos>=starts_at_nanos)
    )
);
CREATE INDEX alert_event_page ON alert_event(alert_id,first_received_at DESC,id DESC);

CREATE TABLE task_alert_context (
    task_id uuid NOT NULL REFERENCES diagnosis_task(id),
    event_id varchar(64) NOT NULL REFERENCES alert_event(id),
    disposition_at_link varchar(32) NOT NULL,
    linked_at timestamptz NOT NULL,
    PRIMARY KEY(task_id,event_id)
);
CREATE INDEX task_alert_context_page ON task_alert_context(task_id,linked_at DESC,event_id DESC);
