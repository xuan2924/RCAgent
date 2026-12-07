package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.model.ModelCaps;
import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class RunBudgetTest {
    @Test
    void rejectedBatchLeavesWholeRemainderAvailable() {
        var budget = new RunBudget(new AgentLimits(3, 4, 4000, 2000));

        assertThat(budget.reserveTools(3)).isTrue();
        assertThat(budget.reserveTools(2)).isFalse();
        assertThat(budget.reserveTools(1)).isTrue();
        assertThat(budget.reserveTools(1)).isFalse();
    }
    @Test
    void modelCallsCannotExceedTheSingleRunRoundBudget() {
        var budget = new RunBudget(new AgentLimits(3, 2, 1000, 1000));
        assertThatCode(budget::modelCall).doesNotThrowAnyException();
        assertThatCode(budget::modelCall).doesNotThrowAnyException();
        assertThatCode(budget::modelCall).doesNotThrowAnyException();
        assertThatThrownBy(budget::modelCall)
                .isInstanceOf(BusinessException.class)
                .hasMessage("运行预算已耗尽");
    }

    @Test
    void tokenAndCostHardCapsStopTheRunAndUnknownUsageIsNeverZero() {
        var tokenCaps =
                new RunBudget(
                        new AgentLimits(8, 10, 1000, 1000),
                        new ModelCaps(100, new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO));
        tokenCaps.recordModelUsage(new DiagnosticModel.Usage(60, 39, 99, "STOP"));
        assertThat(tokenCaps.capReached()).isNull();
        tokenCaps.recordModelUsage(new DiagnosticModel.Usage(1, 0, 1, "STOP"));
        assertThat(tokenCaps.capReached()).isEqualTo("AGENT_TOKEN_BUDGET");
        assertThat(tokenCaps.totalTokens()).isEqualTo(100);

        var costCaps =
                new RunBudget(
                        new AgentLimits(8, 10, 1000, 1000),
                        new ModelCaps(
                                1_000_000,
                                new java.math.BigDecimal("0.0005"),
                                new java.math.BigDecimal("1.0"),
                                new java.math.BigDecimal("1.0")));
        costCaps.recordModelUsage(new DiagnosticModel.Usage(300, 200, 500, "STOP"));
        assertThat(costCaps.capReached()).isEqualTo("AGENT_COST_BUDGET");

        var unknown =
                new RunBudget(
                        new AgentLimits(8, 10, 1000, 1000),
                        new ModelCaps(1_000_000, new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO));
        unknown.recordModelUsage(new DiagnosticModel.Usage(10, null, 10, "STOP"));
        assertThat(unknown.usageUnknown()).isTrue();
        assertThat(unknown.capReached()).isNull();
        assertThat(unknown.totalTokens()).as("reported total still counts without a split").isEqualTo(10);

        var unknownWithoutTotal =
                new RunBudget(
                        new AgentLimits(8, 10, 1000, 1000),
                        new ModelCaps(1_000_000, new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO));
        unknownWithoutTotal.recordModelUsage(null);
        assertThat(unknownWithoutTotal.usageUnknown()).isTrue();
        assertThat(unknownWithoutTotal.totalTokens())
                .as("unknown usage is charged a worst-case CJK estimate, not an English /4")
                .isEqualTo(2600);

        var unknownExhausts =
                new RunBudget(
                        new AgentLimits(8, 10, 1000, 1000),
                        new ModelCaps(1000, new java.math.BigDecimal("1000"), java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO));
        unknownExhausts.recordModelUsage(null);
        assertThat(unknownExhausts.usageUnknown()).isTrue();
        assertThat(unknownExhausts.capReached()).isEqualTo("AGENT_TOKEN_BUDGET");
    }

    @Test
    void concurrentCallsShareAnAtomicToolBudget() throws Exception {
        var budget = new RunBudget(new AgentLimits(8, 10, 1000, 1000));
        var admitted = new AtomicInteger();
        var start = new CountDownLatch(1);
        var pool =
                new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2));
        try {
            Callable<Void> consume =
                    () -> {
                        start.await();
                        for (int i = 0; i < 10; i++) {
                            if (budget.reserveTools(1)) {
                                admitted.incrementAndGet();
                            }
                        }
                        return null;
                    };
            var one = pool.submit(consume);
            var two = pool.submit(consume);
            start.countDown();
            one.get(5, TimeUnit.SECONDS);
            two.get(5, TimeUnit.SECONDS);
            assertThat(admitted).hasValue(10);
        } finally {
            pool.shutdownNow();
        }
    }
}
