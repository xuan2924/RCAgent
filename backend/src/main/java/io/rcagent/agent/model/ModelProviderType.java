package io.rcagent.agent.model;

/**
 * Endpoint dialect. DeepSeek accepts a top-level {@code thinking} object; generic OpenAI-compatible
 * gateways (Azure, vLLM, Ollama) reject unknown top-level fields with HTTP 400, so the field is
 * only sent to endpoints that declare it.
 */
public enum ModelProviderType {
    DEEPSEEK,
    OPENAI_COMPATIBLE
}
