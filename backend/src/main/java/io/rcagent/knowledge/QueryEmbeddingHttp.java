package io.rcagent.knowledge;

import dev.langchain4j.http.client.*;
import dev.langchain4j.http.client.sse.*;
import io.rcagent.common.BoundedResponseBody;
import io.rcagent.common.BusinessException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;

/** SDK query transport: both connection and complete response consumption have a short hard deadline. */
final class QueryEmbeddingHttp implements HttpClientBuilder {
    static final Duration TIMEOUT = Duration.ofMillis(2500);
    public Duration connectTimeout() { return TIMEOUT; }
    public Duration readTimeout() { return TIMEOUT; }
    public HttpClientBuilder connectTimeout(Duration ignored) { return this; }
    public HttpClientBuilder readTimeout(Duration ignored) { return this; }

    public HttpClient build() {
        return new HttpClient() {
            public SuccessfulHttpResponse execute(HttpRequest request) {
                URI uri = URI.create(request.url());
                if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null) throw failure("EMBEDDING_ENDPOINT_INVALID");
                byte[] body = request.body() == null ? new byte[0] : request.body().getBytes(StandardCharsets.UTF_8);
                if (body.length > 1024 * 1024) throw failure("EMBEDDING_INPUT_LIMIT");
                try (var client = java.net.http.HttpClient.newBuilder().connectTimeout(TIMEOUT)
                        .followRedirects(java.net.http.HttpClient.Redirect.NEVER).build()) {
                    var builder = java.net.http.HttpRequest.newBuilder(uri).timeout(TIMEOUT)
                        .method(request.method().name(), java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
                    request.headers().forEach((key, values) -> values.forEach(value -> builder.header(key, value)));
                    var future = client.sendAsync(builder.build(), ignored -> new QueryBody());
                    try {
                        var response = future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                        if (response.statusCode() < 200 || response.statusCode() >= 300) throw failure("EMBEDDING_PROVIDER_FAILED");
                        return SuccessfulHttpResponse.builder().statusCode(response.statusCode()).headers(response.headers().map())
                            .body(new String(response.body(), StandardCharsets.UTF_8)).build();
                    } catch (InterruptedException interrupted) {
                        future.cancel(true);
                        client.shutdownNow();
                        Thread.currentThread().interrupt();
                        throw failure("EMBEDDING_INTERRUPTED");
                    } catch (TimeoutException timeout) {
                        future.cancel(true);
                        client.shutdownNow();
                        throw failure("EMBEDDING_QUERY_TIMEOUT");
                    } catch (ExecutionException failure) {
                        client.shutdownNow();
                        throw failure(failure.getCause() instanceof java.net.http.HttpTimeoutException
                            ? "EMBEDDING_QUERY_TIMEOUT" : "EMBEDDING_PROVIDER_FAILED");
                    }
                }
            }
            public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
                throw failure("EMBEDDING_STREAMING_DISABLED");
            }
        };
    }

    private static final class QueryBody extends BoundedResponseBody {
        QueryBody() { super(256 * 1024); }
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code, "查询向量请求不可用", HttpStatus.BAD_GATEWAY);
    }
}
