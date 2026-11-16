CREATE TABLE workspace_operation (
  id uuid PRIMARY KEY,
  task_id uuid NOT NULL REFERENCES diagnosis_task(id),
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
  completed_at timestamptz
);
CREATE UNIQUE INDEX workspace_one_inflight ON workspace_operation(task_id) WHERE state IN ('PREPARED','EXECUTING','UNCERTAIN');
CREATE INDEX workspace_operation_run ON workspace_operation(task_id,run_id,created_at);
