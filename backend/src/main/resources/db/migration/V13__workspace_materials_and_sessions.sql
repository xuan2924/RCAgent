CREATE TABLE workspace_session (
  run_id uuid PRIMARY KEY,
  task_id uuid NOT NULL REFERENCES diagnosis_task(id),
  state varchar(24) NOT NULL DEFAULT 'ALLOCATING' CHECK (state IN ('ALLOCATING','READY','CLEANUP_PENDING','CLEANED')),
  anchor_name varchar(100) NOT NULL,
  anchor_id varchar(128),
  materials_volume varchar(150) NOT NULL,
  artifacts_volume varchar(150) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  expires_at timestamptz NOT NULL DEFAULT clock_timestamp()+interval '620 seconds'
);
CREATE TABLE workspace_material (
  task_id uuid NOT NULL REFERENCES diagnosis_task(id),
  path varchar(240) NOT NULL,
  content_base64 text NOT NULL,
  byte_length integer NOT NULL CHECK (byte_length BETWEEN 0 AND 65536),
  actor varchar(200) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY(task_id,path)
);
CREATE INDEX workspace_session_cleanup ON workspace_session(state,expires_at);
