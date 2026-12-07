-- Fourth signal: deploy/config/K8s change events, the missing evidence for "what changed" RCA questions.
CREATE TABLE change_event (
    id uuid PRIMARY KEY,
    service varchar(128) NOT NULL CHECK (service ~ '^[a-zA-Z0-9._:-]{1,128}$'),
    environment varchar(64) NOT NULL DEFAULT '',
    change_type varchar(16) NOT NULL CHECK (change_type IN ('DEPLOY','CONFIG','K8S_EVENT','DB_SCHEMA','SCALE')),
    title varchar(512) NOT NULL CHECK (length(btrim(title)) > 0),
    summary text NOT NULL DEFAULT '',
    version_before varchar(128),
    version_after varchar(128),
    actor varchar(128) NOT NULL DEFAULT '',
    source varchar(64) NOT NULL CHECK (length(btrim(source)) > 0),
    occurred_at timestamptz NOT NULL,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX change_event_service_time ON change_event(service, occurred_at DESC);
CREATE INDEX change_event_time ON change_event(occurred_at DESC);
