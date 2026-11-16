-- Older reservations have no trustworthy no-submission evidence: preserve uncertainty.
ALTER TABLE workspace_operation ADD COLUMN creation_started boolean NOT NULL DEFAULT true;
-- New operations explicitly mark submission immediately before Docker create.
ALTER TABLE workspace_operation ALTER COLUMN creation_started SET DEFAULT false;
