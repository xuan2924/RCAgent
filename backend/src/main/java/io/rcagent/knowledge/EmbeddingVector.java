package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;

/** Fixed pgvector space: every stored and query vector is normalized to 1536 finite dimensions. */
final class EmbeddingVector {
    static final int DIMENSIONS = 1536;

    private EmbeddingVector() {}

    static String literal(float[] vector, int dimensions) {
        if (dimensions != DIMENSIONS || vector == null || vector.length != dimensions)
            throw failure("EMBEDDING_DIMENSION_MISMATCH");
        double norm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) throw failure("EMBEDDING_NONFINITE_VECTOR");
            norm += (double) value * value;
        }
        if (norm == 0) throw failure("EMBEDDING_ZERO_VECTOR");
        double magnitude = Math.sqrt(norm);
        var result = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) result.append(',');
            result.append(Float.toString((float) (vector[i] / magnitude)));
        }
        return result.append(']').toString();
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "Embedding向量无效；未降级为伪造向量结果", HttpStatus.BAD_GATEWAY);
    }
}
