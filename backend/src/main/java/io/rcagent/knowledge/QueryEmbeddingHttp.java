package io.rcagent.knowledge;

import java.time.Duration;

/** Online query transport with a short hard deadline; never uses the indexing timeout. */
final class QueryEmbeddingHttp extends EmbeddingHttp {
    static final Duration TIMEOUT = Duration.ofMillis(2500);

    QueryEmbeddingHttp() {
        super(TIMEOUT, MAX_RESPONSE_BYTES);
    }
}
