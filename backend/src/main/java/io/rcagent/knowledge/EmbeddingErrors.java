package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;

/** Error codes and confirmations shared by embedding configuration and index execution. */
final class EmbeddingErrors {
    private EmbeddingErrors() {}

    static BusinessException error(String code) {
        return new BusinessException(code, "Embedding配置或索引尚不可用，请查看配置与索引状态后重试", HttpStatus.CONFLICT);
    }

    static void confirmed(boolean value) {
        if (!value) throw error("EMBEDDING_CONFIRMATION_REQUIRED");
    }

    static void requireCompletion(int changed) {
        if (changed != 1) throw error("EMBEDDING_RETRY_REQUIRED");
    }
}
