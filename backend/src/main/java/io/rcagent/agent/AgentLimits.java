package io.rcagent.agent;

import io.swagger.v3.oas.annotations.media.Schema;

/** Character limits are resource bounds, not exact token or cost accounting. */
public record AgentLimits(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rounds,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int toolCalls,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int contextCharacters,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int responseCharacters) {
    public AgentLimits {
        if (rounds < 1
                || rounds > 32
                || toolCalls < 1
                || toolCalls > 64
                || contextCharacters < 1000
                || contextCharacters > 200000
                || responseCharacters < 1000
                || responseCharacters > 32000) {
            throw new IllegalArgumentException("Invalid agent limits");
        }
    }

    public static AgentLimits defaults() {
        return new AgentLimits(8, 16, 60000, 16000);
    }
}
