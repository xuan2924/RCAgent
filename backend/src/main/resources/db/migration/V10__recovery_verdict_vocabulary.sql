-- [reserved: 18] normalise recovery verdict vocabulary to operational wording.
-- Legacy success verdicts were mock-flavoured; every other legacy value was already an honest
-- failure/uncertainty verdict, so only the success value is renamed. No production data exists,
-- but normalising in-place keeps already-migrated local databases valid.
ALTER TABLE recovery_verification DROP CONSTRAINT recovery_verification_verdict_check;
UPDATE recovery_verification SET verdict='RECOVERED'
    WHERE verdict NOT IN ('RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA');
ALTER TABLE recovery_verification ADD CONSTRAINT recovery_verification_verdict_check
    CHECK (verdict IN ('RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA'));

ALTER TABLE recovery_verification_job DROP CONSTRAINT recovery_verification_job_verdict;
UPDATE recovery_verification_job SET last_verdict='RECOVERED'
    WHERE last_verdict IS NOT NULL
      AND last_verdict NOT IN ('RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA');
ALTER TABLE recovery_verification_job ADD CONSTRAINT recovery_verification_job_verdict
    CHECK (last_verdict IS NULL OR last_verdict IN ('RECOVERED','NOT_RECOVERED','INSUFFICIENT_DATA'));

-- scheduleMissing polls dispatched requests every second; without this partial index the scan
-- degrades with the full remediation history.
CREATE INDEX remediation_request_dispatched ON remediation_request(state) WHERE state='DISPATCHED';
