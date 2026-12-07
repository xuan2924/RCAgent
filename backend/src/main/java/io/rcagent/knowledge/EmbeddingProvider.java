package io.rcagent.knowledge;

/** Independent from the conversation model; implementations must bound network time and response size. */
public interface EmbeddingProvider {
    boolean configured();
    String identity();
    float[] embed(EmbeddingSettings settings, String text);

    /** One provider request for a whole indexing batch; implementations must not loop per text. */
    default java.util.List<float[]> embedBatch(EmbeddingSettings settings, java.util.List<String> texts) {
        return texts.stream().map(text -> embed(settings, text)).toList();
    }

    /** Query inference has a separate 2.5 second network budget; never use the indexing timeout. */
    float[] embedQuery(EmbeddingSettings settings, String text);
}
