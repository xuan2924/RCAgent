package io.rcagent.knowledge;

/** Independent from the conversation model; implementations must bound network time and response size. */
public interface EmbeddingProvider {
    boolean configured();
    String identity();
    float[] embed(EmbeddingSettings settings, String text);
    /** Query inference has a separate 2.5 second network budget; never use the indexing timeout. */
    float[] embedQuery(EmbeddingSettings settings, String text);
}
