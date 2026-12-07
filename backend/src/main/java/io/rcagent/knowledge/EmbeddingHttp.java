package io.rcagent.knowledge;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;

import io.rcagent.common.BoundedResponseBody;
import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Embedding transport with one long-lived JDK HTTP client per model instance. Building the client
 * once (instead of per request) is what makes the provider's TLS/HTTP connection pool reusable.
 * Indexing and query use the same bounded implementation with different deadlines.
 */
class EmbeddingHttp implements HttpClientBuilder {
    private static final int MAX_REQUEST_BYTES = 1024 * 1024;
    static final int MAX_RESPONSE_BYTES = 256 * 1024;
    /** 24 segments x 1536 floats exceed the single-embedding cap; batch reads need more room. */
    static final int MAX_BATCH_RESPONSE_BYTES = 2 * 1024 * 1024;
    private final Duration timeout;
    private final int maxResponseBytes;

    EmbeddingHttp(Duration timeout, int maxResponseBytes) {
        this.timeout = timeout;
        this.maxResponseBytes = maxResponseBytes;
    }

    public Duration connectTimeout() { return timeout; }
    public Duration readTimeout() { return timeout; }
    public HttpClientBuilder connectTimeout(Duration ignored) { return this; }
    public HttpClientBuilder readTimeout(Duration ignored) { return this; }

    public HttpClient build() {
        var client =
                java.net.http.HttpClient.newBuilder()
                        .connectTimeout(timeout)
                        .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                        .build();
        return new HttpClient() {
            public SuccessfulHttpResponse execute(HttpRequest request) {
                URI uri = URI.create(request.url());
                validate(uri);
                byte[] body =
                        request.body() == null
                                ? new byte[0]
                                : request.body().getBytes(StandardCharsets.UTF_8);
                if (body.length > MAX_REQUEST_BYTES) throw failure("EMBEDDING_INPUT_LIMIT");
                var builder =
                        java.net.http.HttpRequest.newBuilder(uri)
                                .timeout(timeout)
                                .method(
                                        request.method().name(),
                                        java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
                request.headers()
                        .forEach(
                                (key, values) ->
                                        values.forEach(value -> builder.header(key, value)));
                var future = client.sendAsync(builder.build(), ignored -> new LimitedBody());
                try {
                    var response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                    if (response.statusCode() < 200 || response.statusCode() >= 300)
                        throw failure("EMBEDDING_PROVIDER_FAILED");
                    return SuccessfulHttpResponse.builder()
                            .statusCode(response.statusCode())
                            .headers(response.headers().map())
                            .body(new String(response.body(), StandardCharsets.UTF_8))
                            .build();
                } catch (InterruptedException interrupted) {
                    future.cancel(true);
                    Thread.currentThread().interrupt();
                    throw failure("EMBEDDING_INTERRUPTED");
                } catch (TimeoutException timeout) {
                    future.cancel(true);
                    throw failure("EMBEDDING_QUERY_TIMEOUT");
                } catch (ExecutionException failure) {
                    throw failure(failure.getCause() instanceof java.net.http.HttpTimeoutException
                            ? "EMBEDDING_QUERY_TIMEOUT" : "EMBEDDING_PROVIDER_FAILED");
                }
            }

            public void execute(
                    HttpRequest request,
                    ServerSentEventParser parser,
                    ServerSentEventListener listener) {
                throw failure("EMBEDDING_STREAMING_DISABLED");
            }
        };
    }

    private static void validate(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null
                || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))
                || uri.getUserInfo() != null)
            throw failure("EMBEDDING_ENDPOINT_INVALID");
    }

    private final class LimitedBody extends BoundedResponseBody {
        LimitedBody() { super(maxResponseBytes); }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "Embedding请求失败", HttpStatus.BAD_GATEWAY);
    }
}
