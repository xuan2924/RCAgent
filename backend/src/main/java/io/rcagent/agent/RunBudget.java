package io.rcagent.agent;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.concurrent.atomic.AtomicInteger;

/** One budget per parent lease attempt, shared by all role contexts. */
public final class RunBudget {
    private final AtomicInteger models = new AtomicInteger(), tools = new AtomicInteger();
    private final AgentLimits limits;

    public RunBudget(AgentLimits limits) {
        this.limits = limits;
    }

    public void modelCall(boolean child) {
        claim(models, limits.rounds() - (child ? 1 : 0), "AGENT_ROUND_BUDGET");
    }

    public void toolCall() {
        claim(tools, limits.toolCalls(), "AGENT_TOOL_BUDGET");
    }

    private static void claim(AtomicInteger used, int maximum, String code) {
        while (true) {
            int value = used.get();
            if (value >= maximum)
                throw new BusinessException(code, "父运行共享预算已耗尽", HttpStatus.UNPROCESSABLE_ENTITY);
            if (used.compareAndSet(value, value + 1)) return;
        }
    }
}
