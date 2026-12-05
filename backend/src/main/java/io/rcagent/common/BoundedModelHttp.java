package io.rcagent.common;

import dev.langchain4j.http.client.*;
import dev.langchain4j.http.client.sse.*;

import io.rcagent.common.BoundedResponseBody;
import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;

/** Non-streaming SDK transport with a byte cap before response deserialization. */
public final class BoundedModelHttp implements HttpClientBuilder {
    private Duration connect = Duration.ofSeconds(5), read = Duration.ofSeconds(30);

    public Duration connectTimeout() {
        return connect;
    }

    public Duration readTimeout() {
        return read;
    }

    public HttpClientBuilder connectTimeout(Duration value) {
        connect = value;
        return this;
    }

    public HttpClientBuilder readTimeout(Duration value) {
        read = value;
        return this;
    }

    public dev.langchain4j.http.client.HttpClient build() {
        // SDK may request a longer timeout; deployment policy remains bounded.
        Duration timeout =
                read == null || read.compareTo(Duration.ofSeconds(30)) > 0
                        ? Duration.ofSeconds(30)
                        : read;
        return new dev.langchain4j.http.client.HttpClient() {
            public SuccessfulHttpResponse execute(dev.langchain4j.http.client.HttpRequest request) {
                byte[] body =
                        request.body() == null
                                ? new byte[0]
                                : request.body().getBytes(StandardCharsets.UTF_8);
                if (body.length > 1024 * 1024) throw failure("MODEL_REQUEST_LIMIT");
                URI uri = URI.create(request.url());
                String scheme = uri.getScheme();
                if (scheme == null
                        || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                        || uri.getUserInfo() != null)
                    throw failure("MODEL_ENDPOINT_INVALID");
                try (var client =
                        java.net.http.HttpClient.newBuilder()
                                .connectTimeout(Duration.ofSeconds(5))
                                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                                .build()) {
                    var builder =
                            java.net.http.HttpRequest.newBuilder(uri)
                                    .timeout(timeout)
                                    .method(
                                            request.method().name(),
                                            java.net.http.HttpRequest.BodyPublishers.ofByteArray(
                                                    body));
                    request.headers()
                            .forEach(
                                    (key, values) ->
                                            values.forEach(value -> builder.header(key, value)));
                    var future = client.sendAsync(builder.build(), ignored -> new LimitedBody());
                    try {
                        var response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                        if (response.statusCode() < 200 || response.statusCode() >= 300)
                            throw failure("MODEL_PROVIDER_FAILED");
                        return SuccessfulHttpResponse.builder()
                                .statusCode(response.statusCode())
                                .headers(response.headers().map())
                                .body(new String(response.body(), StandardCharsets.UTF_8))
                                .build();
                    } catch (InterruptedException e) {
                        future.cancel(true);
                        client.shutdownNow();
                        Thread.currentThread().interrupt();
                        throw failure("AGENT_INTERRUPTED");
                    } catch (TimeoutException e) {
                        future.cancel(true);
                        client.shutdownNow();
                        throw failure("MODEL_TIMEOUT");
                    } catch (ExecutionException e) {
                        client.shutdownNow();
                        throw failure("MODEL_TRANSPORT_FAILED");
                    }
                }
            }

            public void execute(
                    dev.langchain4j.http.client.HttpRequest request,
                    ServerSentEventParser parser,
                    ServerSentEventListener listener) {
                throw failure("MODEL_STREAMING_DISABLED");
            }
        };
    }

    public static final class LimitedBody extends BoundedResponseBody {
        public LimitedBody() {
            super(256 * 1024);
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "模型请求失败或超过资源限制", HttpStatus.BAD_GATEWAY);
    }
}
