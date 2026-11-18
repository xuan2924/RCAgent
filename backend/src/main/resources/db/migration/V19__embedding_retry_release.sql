ALTER TABLE embedding_request ADD COLUMN retry_released boolean NOT NULL DEFAULT false;
CREATE INDEX embedding_request_failed_candidate ON embedding_request(configuration_version,entry_id,entry_version)
    WHERE state='FAILED' AND NOT retry_released;
