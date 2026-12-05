package io.rcagent.agent.model;

/** One bounded HTTP round trip; retry, circuit breaking and failover belong to the gateway. */
public interface ModelTransport {
    String chat(ModelEndpoint endpoint, String requestJson);
}
