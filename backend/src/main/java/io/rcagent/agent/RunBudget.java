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

    private final java.util.concurrent.atomic.AtomicBoolean repairUsed = new java.util.concurrent.atomic.AtomicBoolean();
    boolean reserveRepair() { return repairUsed.compareAndSet(false, true); }

    public int modelCall(boolean child) {
        return claim(models, limits.rounds() - (child ? 1 : 0), "AGENT_ROUND_BUDGET");
    }

    int remainingModels(boolean child) { return limits.rounds() - (child ? 1 : 0) - models.get(); }

    boolean reserveTools(int count) {
        if (count < 1) throw new IllegalArgumentException("Empty batch");
        while (true) {
            int used = tools.get();
            if (count > limits.toolCalls() - used) return false;
            if (tools.compareAndSet(used, used + count)) return true;
        }
    }

    public void toolCall() {
        if (!reserveTools(1)) throw new BusinessException("AGENT_TOOL_BUDGET", "父运行共享预算已耗尽", HttpStatus.UNPROCESSABLE_ENTITY);
    }

    private static int claim(AtomicInteger used, int maximum, String code) {
        while (true) {
            int value = used.get();
            if (value >= maximum)
                throw new BusinessException(code, "父运行共享预算已耗尽", HttpStatus.UNPROCESSABLE_ENTITY);
            if (used.compareAndSet(value, value + 1)) return maximum - value - 1;
        }
    }
}
