package io.rcagent.telemetry.changes;

/** The fourth telemetry signal: deployment, configuration, Kubernetes, schema and scaling events. */
public enum ChangeType { DEPLOY, CONFIG, K8S_EVENT, DB_SCHEMA, SCALE }
