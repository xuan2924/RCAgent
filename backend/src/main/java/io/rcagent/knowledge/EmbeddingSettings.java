package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;

public record EmbeddingSettings(long version, boolean enabled, String model, int dimensions,
                                double minimumScore, String providerIdentity) {
    public void validate() {
        if (version < 1 || model == null || !model.matches("[a-zA-Z0-9._:/-]{1,128}")
            || dimensions != 1536
            || !Double.isFinite(minimumScore) || minimumScore < -1 || minimumScore > 1)
            throw new BusinessException("EMBEDDING_INPUT_INVALID", "Embedding模型、维度（固定1536）、相似度或版本无效", HttpStatus.BAD_REQUEST);
    }
}
