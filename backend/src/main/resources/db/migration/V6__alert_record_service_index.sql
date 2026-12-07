-- Service-scoped alert history: the list endpoint filters by service and orders by (created_at DESC, id DESC).
CREATE INDEX alert_record_service_page ON alert_record(service, created_at DESC, id DESC);
