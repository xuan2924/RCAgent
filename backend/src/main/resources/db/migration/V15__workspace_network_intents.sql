ALTER TABLE workspace_operation ADD COLUMN cleanup_attempted_at timestamptz;
CREATE TABLE workspace_network (
  operation_id uuid PRIMARY KEY REFERENCES workspace_operation(id),
  task_id uuid NOT NULL REFERENCES diagnosis_task(id),
  run_id uuid NOT NULL,
  target varchar(260) NOT NULL,
  pinned_ipv4 varchar(15) NOT NULL,
  network_name varchar(100) NOT NULL,
  network_id varchar(128),
  network_started boolean NOT NULL DEFAULT false,
  proxy_name varchar(100) NOT NULL,
  proxy_id varchar(128),
  proxy_started boolean NOT NULL DEFAULT false,
  state varchar(24) NOT NULL DEFAULT 'ALLOCATING' CHECK (state IN ('ALLOCATING','ACTIVE','CLEANUP_PENDING','CLEANED')),
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  cleanup_attempted_at timestamptz
);
CREATE INDEX workspace_network_pending ON workspace_network(task_id,run_id,state);
