package io.rcagent.agent.model;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared model-call resilience state: exponential-backoff retry for transient transport failures,
 * a circuit breaker per endpoint, and primary-to-backup failover. The primary is retried only for
 * connection errors, timeouts, 408, 429 and 5xx; semantic 4xx responses are never retried. The
 * request body is encoded per endpoint, so failover sends the backup model name rather than the
 * primary one; a completed call reports the model name that actually answered so the invocation
 * ledger stays truthful. Retry wraps the endpoint circuit breaker (Resilience4j's recommended
 * order), so every retried attempt is itself recorded and the threshold counts consecutive failed
 * attempts. An attempt denied by an open circuit is never retried, which is what triggers failover.
 */
public final class ModelGateway {
    private final ModelProperties properties;
    private final ModelTransport transport;
    private final Retry retry;
    private final CircuitBreaker primaryCircuit;
    private final CircuitBreaker backupCircuit;

    public ModelGateway(ModelProperties properties, ModelTransport transport) {
        this.properties = properties;
        this.transport = transport;
        this.retry =
                Retry.of(
                        "model-call",
                        RetryConfig.<String>custom()
                                .maxAttempts(properties.retryMaxAttempts())
                                .intervalFunction(
                                        IntervalFunction.ofExponentialBackoff(
                                                Duration.ofMillis(
                                                        properties.retryInitialBackoffMillis()),
                                                properties.retryBackoffMultiplier()))
                                .retryOnException(
                                        failure ->
                                                failure instanceof ModelCallException call
                                                        && call.retryable())
                                .failAfterMaxAttempts(false)
                                .build());
        this.primaryCircuit = circuit("model-primary");
        this.backupCircuit = circuit("model-backup");
    }

    public record Reply(String model, String body) {}

    public Reply chat(ModelEndpoint primary, Function<String, String> requestBody) {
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
            Function<String, String> requestBody,
            RuntimeException primaryFailure) {
        if (!properties.backupConfigured()) throw translate(primaryFailure);
        var backup =
                new ModelEndpoint(
                        properties.backupBaseUrl(),
                        properties.backupApiKey(),
                        properties.backupModelOr(primary.model()));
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
            Function<String, String> requestBody) {
        // Encode once per endpoint so every retry sends the same bytes with that endpoint's model.
        String body = requestBody.apply(endpoint.model());
        Supplier<String> call = () -> transport.chat(endpoint, body);
        return Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuit, call)).get();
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
