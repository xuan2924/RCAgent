ALTER TABLE diagnosis_task
    ADD COLUMN request_id varchar(128),
    ADD COLUMN request_digest varchar(64);

CREATE UNIQUE INDEX diagnosis_task_manual_request_uq
    ON diagnosis_task (created_by, request_id) WHERE request_id IS NOT NULL;
