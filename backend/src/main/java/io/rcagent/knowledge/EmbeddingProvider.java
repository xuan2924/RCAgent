package io.rcagent.knowledge;

/** Independent from the conversation model; implementations must bound network time and response size. */
public interface EmbeddingProvider {
    boolean configured();
    String identity();
    float[] embed(EmbeddingSettings settings, String text);
}
