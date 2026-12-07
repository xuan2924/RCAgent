package io.rcagent.telemetry.read;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.rcagent.common.BusinessException;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * UI, Agent and Recovery reads draw on separate semaphore bulkheads, so one side filling up cannot consume the others'
 * permits. A full bulkhead fails fast with a retryable error instead of queueing behind slow storage.
 */
@Component
public class ReadBulkheads {
    static final int DEFAULT_UI_CALLS = 16, DEFAULT_AGENT_CALLS = 8, DEFAULT_RECOVERY_CALLS = 4;
    static final Duration DEFAULT_MAX_WAIT = Duration.ofMillis(200);
    private final Bulkhead ui, agent, recovery;

    public ReadBulkheads() { this(DEFAULT_UI_CALLS, DEFAULT_AGENT_CALLS, DEFAULT_RECOVERY_CALLS, DEFAULT_MAX_WAIT); }

    public ReadBulkheads(int uiCalls, int agentCalls, Duration maxWait) {
        this(uiCalls, agentCalls, DEFAULT_RECOVERY_CALLS, maxWait);
    }

    /** Explicit capacities for tests and tuning; the Spring bean binds {@link ReadBulkheadsProperties}. */
    public ReadBulkheads(int uiCalls, int agentCalls, int recoveryCalls, Duration maxWait) {
        this.ui = create("observation-read-ui", uiCalls, maxWait);
        this.agent = create("observation-read-agent", agentCalls, maxWait);
        this.recovery = create("observation-read-recovery", recoveryCalls, maxWait);
    }

    /** Slices that import the bulkhead without binding properties still get the shipped defaults. */
    @org.springframework.beans.factory.annotation.Autowired
    public ReadBulkheads(java.util.Optional<ReadBulkheadsProperties> config) {
        this(config.map(ReadBulkheadsProperties::ui).orElse(DEFAULT_UI_CALLS),
                config.map(ReadBulkheadsProperties::agent).orElse(DEFAULT_AGENT_CALLS),
                config.map(ReadBulkheadsProperties::recovery).orElse(DEFAULT_RECOVERY_CALLS),
                config.map(ReadBulkheadsProperties::maxWait).orElse(DEFAULT_MAX_WAIT));
    }

    public <T> T ui(Supplier<T> read) { return run(ui, read); }

    public <T> T agent(Supplier<T> read) { return run(agent, read); }

    public <T> T recovery(Supplier<T> read) { return run(recovery, read); }

    private static Bulkhead create(String name, int calls, Duration maxWait) {
        return Bulkhead.of(name, BulkheadConfig.custom().maxConcurrentCalls(calls).maxWaitDuration(maxWait).build());
    }

    private static <T> T run(Bulkhead bulkhead, Supplier<T> read) {
        try {
            return Bulkhead.decorateSupplier(bulkhead, read).get();
        } catch (BulkheadFullException e) {
            throw new BusinessException("READ_BULKHEAD_FULL", "观测读取并发已满，请稍后重试", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
