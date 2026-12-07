-- A alias is unique only inside one (source_system, domain_id) CMDB scope, so gateway/api may exist per domain.
ALTER TABLE service_alias DROP CONSTRAINT service_alias_pkey;
ALTER TABLE service_alias ADD CONSTRAINT service_alias_pkey PRIMARY KEY (source_system, domain_id, alias);
CREATE INDEX service_alias_alias ON service_alias(alias);
