package io.rcagent.task;

/** How idle workers learn that a task became claimable. PostgreSQL remains the durable queue. */
public enum WakeupMode {
    /** Dedicated unpooled LISTEN connection; start never depends on it. */
    PG_LISTEN,
    /** Redis Pub/Sub broadcast after commit, with the fallback poll as a safety net. */
    REDIS_PUBSUB,
    /** No cross-node signal; claim on the fallback interval. */
    POLLING
}
