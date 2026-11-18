package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class RunBudgetTest {
    @Test
    void concurrentRolesCanAcquireOnlyOneRepairPermit() {
        var budget = new RunBudget(AgentLimits.defaults());
        assertThat(java.util.stream.IntStream.range(0, 20).parallel().filter(i -> budget.reserveRepair()).count()).isOne();
    }

    @Test
    void rejectedBatchLeavesWholeRemainderAvailable() {
        var budget = new RunBudget(new AgentLimits(3, 4, 4000, 2000));
        assertThat(budget.reserveTools(3)).isTrue();
        assertThat(budget.reserveTools(2)).isFalse();
        assertThat(budget.reserveTools(1)).isTrue();
        assertThat(budget.reserveTools(1)).isFalse();
    }
    @Test
    void childrenCannotSpendTheParentsFinalModelRound() {
        var budget = new RunBudget(new AgentLimits(3, 2, 1000, 1000));
        budget.modelCall(false);
        budget.modelCall(true);
        assertThatThrownBy(() -> budget.modelCall(true)).isInstanceOf(BusinessException.class);
        assertThatCode(() -> budget.modelCall(false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> budget.modelCall(false)).isInstanceOf(BusinessException.class);
    }

    @Test
    void concurrentChildrenShareAnAtomicToolBudget() throws Exception {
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
                            try {
                                budget.toolCall();
                                admitted.incrementAndGet();
                            } catch (BusinessException exhausted) {
                                assertThat(exhausted.code()).isEqualTo("AGENT_TOOL_BUDGET");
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
