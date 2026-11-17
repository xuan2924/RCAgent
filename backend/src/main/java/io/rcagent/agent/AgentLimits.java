package io.rcagent.agent;

/** Character limits are resource bounds, not exact token or cost accounting. */
public record AgentLimits(
        int rounds, int toolCalls, int contextCharacters, int responseCharacters) {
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
