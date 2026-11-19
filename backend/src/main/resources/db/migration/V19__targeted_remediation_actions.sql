ALTER TABLE simulated_remediation DROP CONSTRAINT IF EXISTS simulated_remediation_action_check;
ALTER TABLE simulated_remediation ADD CONSTRAINT simulated_remediation_action_check
    CHECK (action IN (
        'RESTORE_MOCK_OUTPUT',
        'EXPAND_DB_POOL',
        'ISOLATE_SLOW_DOWNSTREAM',
        'ROLLBACK_BAD_DEPLOY',
        'RELIEVE_CPU_THROTTLE'
    ));
