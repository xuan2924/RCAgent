CREATE TABLE diagnosis_admission_guard (singleton boolean PRIMARY KEY CHECK (singleton));
INSERT INTO diagnosis_admission_guard VALUES (true);
ALTER TABLE diagnosis_task
  ADD COLUMN source_type varchar(16) NOT NULL DEFAULT 'MANUAL' CHECK (source_type IN ('MANUAL','ALERT')),
  ADD COLUMN queue_deadline_at timestamptz;
UPDATE diagnosis_task SET source_type='ALERT' WHERE created_by LIKE 'system:alertmanager:%';
UPDATE diagnosis_task SET queue_deadline_at=created_at+interval '600 seconds' WHERE status IN ('QUEUED','RUNNING','WAITING_APPROVAL');
CREATE INDEX diagnosis_task_queued ON diagnosis_task(created_at ASC,id ASC) WHERE status='QUEUED';
CREATE INDEX diagnosis_task_active_source ON diagnosis_task(source_type) WHERE status IN ('QUEUED','RUNNING','WAITING_APPROVAL');
