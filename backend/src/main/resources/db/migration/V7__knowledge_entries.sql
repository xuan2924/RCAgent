CREATE TABLE knowledge_entry (
    id UUID PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    source VARCHAR(1000) NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    report_task UUID REFERENCES diagnosis_task(id),
    report_run UUID,
    created_by VARCHAR(128) NOT NULL,
    updated_by VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(report_task,report_run),
    CHECK((report_task IS NULL) = (report_run IS NULL))
);
CREATE INDEX knowledge_recent ON knowledge_entry(updated_at DESC,id DESC);
CREATE TABLE knowledge_audit (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    entry_id UUID NOT NULL,
    version BIGINT NOT NULL,
    action VARCHAR(16) NOT NULL CHECK(action IN ('IMPORT','UPDATE','DELETE','REPORT_IMPORT')),
    actor VARCHAR(128) NOT NULL,
    source VARCHAR(1000) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX knowledge_audit_entry ON knowledge_audit(entry_id,occurred_at);
