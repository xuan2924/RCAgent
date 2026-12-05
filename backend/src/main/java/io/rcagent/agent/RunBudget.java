package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.model.ModelCaps;
import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

/** One budget per lease attempt: rounds, tool calls, tokens and estimated model cost. */
public final class RunBudget {
    private final AtomicInteger models = new AtomicInteger(), tools = new AtomicInteger();
    private final AgentLimits limits;
    private final ModelCaps caps;
    private long totalTokens;
    private BigDecimal estimatedCostUsd = BigDecimal.ZERO.setScale(8);
    private boolean usageUnknown;

    public RunBudget(AgentLimits limits) {
        this(limits, ModelCaps.defaults());
    }

    public RunBudget(AgentLimits limits, ModelCaps caps) {
        this.limits = limits;
        this.caps = java.util.Objects.requireNonNull(caps);
    }

    /**
     * Charges one completed model response. Missing usage is never treated as zero: the run is
     * charged the largest bounded context/response the runtime can exchange, so an unaccountable
     * provider cannot silently bypass a hard cap.
     */
    public synchronized void recordModelUsage(DiagnosticModel.Usage usage) {
        if (usage == null
                || usage.inputTokens() == null
                || usage.outputTokens() == null
                || usage.inputTokens() < 0
                || usage.outputTokens() < 0) {
            usageUnknown = true;
            if (usage != null && usage.totalTokens() != null) {
                int total = Math.max(0, usage.totalTokens());
                totalTokens += total;
                estimatedCostUsd = estimatedCostUsd.add(caps.worstCaseCostOf(total));
                return;
            }
            int estimatedInput = Math.max(1, limits.contextCharacters() / 4);
            int estimatedOutput = Math.max(1, Math.min(4096, limits.responseCharacters()));
            totalTokens += (long) estimatedInput + estimatedOutput;
            estimatedCostUsd = estimatedCostUsd.add(caps.costOf(estimatedInput, estimatedOutput));
            return;
        }
        long split = (long) usage.inputTokens() + usage.outputTokens();
        long reported =
                usage.totalTokens() == null
                        ? split
                        : Math.max(Math.max(0, usage.totalTokens()), split);
        totalTokens += Math.max(0, reported);
        estimatedCostUsd =
                estimatedCostUsd.add(caps.costOf(usage.inputTokens(), usage.outputTokens()));
    }

    /** Null while the run may continue; otherwise the queryable stop reason. */
    public synchronized String capReached() {
        if (totalTokens >= caps.maxTotalTokens()) return "AGENT_TOKEN_BUDGET";
        if (estimatedCostUsd.compareTo(caps.maxCostUsd()) >= 0) return "AGENT_COST_BUDGET";
        return null;
    }

    public synchronized long totalTokens() {
        return totalTokens;
    }

    public synchronized BigDecimal estimatedCostUsd() {
        return estimatedCostUsd;
    }

    public synchronized boolean usageUnknown() {
        return usageUnknown;
    }

    public int modelCall() {
        return claim(models, limits.rounds(), "AGENT_ROUND_BUDGET");
    }

    int remainingModels() { return limits.rounds() - models.get(); }

    boolean reserveTools(int count) {
        if (count < 1) throw new IllegalArgumentException("Empty batch");
        while (true) {
            int used = tools.get();
            if (count > limits.toolCalls() - used) return false;
            if (tools.compareAndSet(used, used + count)) return true;
        }
    }

    private static int claim(AtomicInteger used, int maximum, String code) {
        while (true) {
            int value = used.get();
            if (value >= maximum)
                throw new BusinessException(code, "运行预算已耗尽", HttpStatus.UNPROCESSABLE_ENTITY);
            if (used.compareAndSet(value, value + 1)) return maximum - value - 1;
        }
    }
}
