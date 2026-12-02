-- The invocation ledger records the model that actually answered, including backup failover.
ALTER TABLE agent_model_invocation ADD COLUMN model varchar(128);
