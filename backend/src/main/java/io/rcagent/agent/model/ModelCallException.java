package io.rcagent.agent.model;

/**
 * Transport-level failure with an explicit retry classification. Messages are constant so provider
 * bodies, request contents and credentials can never leak through an exception chain.
 */
public final class ModelCallException extends RuntimeException {
    private final String code;
    private final boolean retryable;
    private final Long retryAfterMillis;

    private ModelCallException(String code, boolean retryable, Long retryAfterMillis) {
        super("模型调用失败");
        this.code = code;
        this.retryable = retryable;
        this.retryAfterMillis = retryAfterMillis;
    }

    public static ModelCallException transientFailure(String code) {
        return new ModelCallException(code, true, null);
    }

    /** HTTP 429 may instruct the retry cadence; the delay is capped by the gateway. */
    public static ModelCallException transientFailure(String code, Long retryAfterMillis) {
        return new ModelCallException(code, true, retryAfterMillis);
    }

    public static ModelCallException semanticFailure(String code) {
        return new ModelCallException(code, false, null);
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }

    public Long retryAfterMillis() {
        return retryAfterMillis;
    }
}
