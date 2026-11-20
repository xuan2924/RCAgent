package io.rcagent.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("rcagent.agent")
public record AgentMode(boolean allowDelegation, boolean interactiveApproval) {}
