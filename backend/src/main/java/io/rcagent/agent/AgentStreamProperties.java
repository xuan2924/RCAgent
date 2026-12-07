package io.rcagent.agent;

import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Bounds on the SSE war-room fan-out; one DB cursor is shared per task regardless of viewers. */
@ConfigurationProperties("rcagent.agent.streams")
@Validated
public record AgentStreamProperties(
        @DefaultValue("256") @Min(1) int maxObserversPerTask,
        @DefaultValue("1024") @Min(1) int maxObserversTotal) {}
