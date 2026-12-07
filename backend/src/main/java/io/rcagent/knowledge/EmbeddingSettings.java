package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;

public record EmbeddingSettings(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String model,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int dimensions,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double minimumScore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String providerIdentity) {
    public void validate() {
        if (version < 1 || model == null || !model.matches("[a-zA-Z0-9._:/-]{1,128}")
            || (dimensions != 1024 && dimensions != 1536)
            || !Double.isFinite(minimumScore) || minimumScore < -1 || minimumScore > 1)
            throw new BusinessException("EMBEDDING_INPUT_INVALID", "Embedding模型、维度（1024或1536）、相似度或版本无效", HttpStatus.BAD_REQUEST);
    }
}
