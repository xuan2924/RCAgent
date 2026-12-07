-- Heartbeat renewal looks running leases up by token; the partial index keeps that scan bounded.
CREATE INDEX diagnosis_task_running_lease ON diagnosis_task(lease_token) WHERE status='RUNNING';
