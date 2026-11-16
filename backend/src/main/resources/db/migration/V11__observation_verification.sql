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
CREATE INDEX simulated_verification_pending ON simulated_verification(state,evaluate_after);
