package io.rcagent.agent.model;

/**
 * Transport-level failure with an explicit retry classification. Messages are constant so provider
 * bodies, request contents and credentials can never leak through an exception chain.
 */
public final class ModelCallException extends RuntimeException {
    private final String code;
    private final boolean retryable;

    private ModelCallException(String code, boolean retryable) {
        super("模型调用失败");
        this.code = code;
        this.retryable = retryable;
    }

    public static ModelCallException transientFailure(String code) {
        return new ModelCallException(code, true);
    }

    public static ModelCallException semanticFailure(String code) {
        return new ModelCallException(code, false);
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
