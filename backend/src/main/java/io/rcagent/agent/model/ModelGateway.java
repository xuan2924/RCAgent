package io.rcagent.agent.model;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.LongConsumer;

/**
 * Shared model-call resilience state: exponential random-backoff retry for transient transport
 * failures, a circuit breaker per endpoint, and primary-to-backup failover. The primary is retried
 * only for connection errors, timeouts, 408, 429 and 5xx; semantic 4xx responses are never retried.
 * A 429 {@code Retry-After} header overrides the computed jittered delay. The request body is encoded
 * per endpoint, so failover sends the backup model name and dialect rather than the primary one; a
 * completed call reports the model name that actually answered so the invocation ledger stays
 * truthful. Retry wraps the endpoint circuit breaker (Resilience4j's recommended order), so every
 * retried attempt is itself recorded and the threshold counts consecutive failed attempts. An
 * attempt denied by an open circuit is never retried, which is what triggers failover.
 */
public final class ModelGateway {
    static final long MAX_RETRY_AFTER_MILLIS = 30_000;

    private final ModelProperties properties;
    private final ModelTransport transport;
    private final CircuitBreaker primaryCircuit;
    private final CircuitBreaker backupCircuit;
    private final DoubleSupplier jitter;
    private final LongConsumer sleeper;

    public ModelGateway(ModelProperties properties, ModelTransport transport) {
        this(
                properties,
                transport,
                ThreadLocalRandom.current()::nextDouble,
                ModelGateway::sleep);
    }

    /** Deterministic hooks for tests; production uses thread-local randomness and Thread.sleep. */
    ModelGateway(
            ModelProperties properties,
            ModelTransport transport,
            DoubleSupplier jitter,
            LongConsumer sleeper) {
        this.properties = properties;
        this.transport = transport;
        this.jitter = jitter;
        this.sleeper = sleeper;
        this.primaryCircuit = circuit("model-primary");
        this.backupCircuit = circuit("model-backup");
    }

    public record Reply(String model, String body) {}

    public Reply chat(ModelEndpoint primary, Function<ModelEndpoint, String> requestBody) {
        try {
            return new Reply(primary.model(), invoke(primary, primaryCircuit, requestBody));
        } catch (CallNotPermittedException open) {
            return failover(primary, requestBody, open);
        } catch (ModelCallException failure) {
            if (!failure.retryable()) throw translate(failure);
            return failover(primary, requestBody, failure);
        }
    }

    private Reply failover(
            ModelEndpoint primary,
            Function<ModelEndpoint, String> requestBody,
            RuntimeException primaryFailure) {
        if (!properties.backupConfigured()) throw translate(primaryFailure);
        var backup =
                new ModelEndpoint(
                        properties.backupBaseUrl(),
                        properties.backupApiKey(),
                        properties.backupModelOr(primary.model()),
                        properties.backupProviderType());
        try {
            return new Reply(backup.model(), invoke(backup, backupCircuit, requestBody));
        } catch (CallNotPermittedException open) {
            open.addSuppressed(primaryFailure);
            throw translate(open);
        } catch (ModelCallException failure) {
            failure.addSuppressed(primaryFailure);
            throw translate(failure);
        }
    }

    private String invoke(
            ModelEndpoint endpoint,
            CircuitBreaker circuit,
            Function<ModelEndpoint, String> requestBody) {
        // Encode once per endpoint so every retry sends the same bytes with that endpoint's model
        // and provider dialect.
        String body = requestBody.apply(endpoint);
        for (int attempt = 1; ; attempt++) {
            try {
                return CircuitBreaker.decorateSupplier(circuit, () -> transport.chat(endpoint, body))
                        .get();
            } catch (CallNotPermittedException open) {
                throw open;
            } catch (ModelCallException failure) {
                if (!failure.retryable() || attempt >= properties.retryMaxAttempts()) throw failure;
                sleeper.accept(delayMillis(attempt, failure));
            }
        }
    }

    private long delayMillis(int attempt, ModelCallException failure) {
        if (failure.retryAfterMillis() != null)
            return Math.min(MAX_RETRY_AFTER_MILLIS, Math.max(0, failure.retryAfterMillis()));
        double base =
                properties.retryInitialBackoffMillis()
                        * Math.pow(properties.retryBackoffMultiplier(), attempt - 1);
        // "Equal jitter": half the exponential delay is fixed, half is random. This keeps the
        // retry storm from synchronizing across replicas while never sleeping shorter than 0.5x.
        return Math.max(0, (long) (base * (0.5 + 0.5 * clampedJitter())));
    }

    private double clampedJitter() {
        double value = jitter.getAsDouble();
        return Double.isFinite(value) ? Math.min(1.0, Math.max(0.0, value)) : 0.5;
    }

    private static void sleep(long millis) {
        if (millis <= 0) return;
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw ModelCallException.semanticFailure("AGENT_INTERRUPTED");
        }
    }

    private CircuitBreaker circuit(String name) {
        return CircuitBreaker.of(
                name,
                CircuitBreakerConfig.custom()
                        .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                        .slidingWindowSize(properties.circuitFailureThreshold())
                        .minimumNumberOfCalls(properties.circuitFailureThreshold())
                        .failureRateThreshold(100)
                        .waitDurationInOpenState(
                                Duration.ofSeconds(properties.circuitOpenSeconds()))
                        .permittedNumberOfCallsInHalfOpenState(1)
                        .recordException(
                                failure ->
                                        failure instanceof ModelCallException call
                                                && call.retryable())
                        .build());
    }

    private static BusinessException translate(RuntimeException failure) {
        if (failure instanceof ModelCallException call) {
            if ("AGENT_INTERRUPTED".equals(call.code()))
                return new BusinessException(
                        "AGENT_INTERRUPTED", "诊断运行已被中断", HttpStatus.CONFLICT);
            if ("MODEL_REQUEST_LIMIT".equals(call.code())
                    || "MODEL_RESPONSE_LIMIT".equals(call.code())
                    || "MODEL_ENDPOINT_INVALID".equals(call.code()))
                return new BusinessException(
                        call.code(), "模型请求失败或超过资源限制", HttpStatus.BAD_GATEWAY);
        }
        return new BusinessException(
                "MODEL_PROVIDER_FAILED", "远端模型请求失败", HttpStatus.BAD_GATEWAY);
    }
}
