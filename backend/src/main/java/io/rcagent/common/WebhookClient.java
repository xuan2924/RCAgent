package io.rcagent.common;

import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Bounded webhook POST shared by outbound-event delivery and remediation dispatch: one endpoint
 * shape/token validation, a small concurrency gate, one long-lived reusable client, response byte
 * cap and cancel-on-timeout/cancel-on-interrupt. Callers map status and acknowledgement semantics.
 *
 * <p>Query parameters are allowed because enterprise chat/ITSM webhooks (DingTalk, WeCom, Feishu,
 * token-authenticated gates) routinely carry credentials there. User info and fragments are not.
 */
public final class WebhookClient {
    static final int MAX_RESPONSE_BYTES = 16 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    private final Semaphore requests;
    private final HttpClient client;
    private final String busyCode;
    private final String busyMessage;

    public WebhookClient(int concurrency, String busyCode, String busyMessage) {
        this(
                concurrency,
                busyCode,
                busyMessage,
                () ->
                        HttpClient.newBuilder()
                                .connectTimeout(CONNECT_TIMEOUT)
                                .followRedirects(HttpClient.Redirect.NEVER)
                                .build());
    }

    WebhookClient(
            int concurrency,
            String busyCode,
            String busyMessage,
            Supplier<HttpClient> clients) {
        if (concurrency < 1) throw new IllegalArgumentException("Webhook concurrency must be positive");
        this.requests = new Semaphore(concurrency);
        this.busyCode = busyCode;
        this.busyMessage = busyMessage;
        // One client per adapter: pooled connections are reused and never closed per request.
        this.client = java.util.Objects.requireNonNull(clients.get(), "HttpClient");
    }

    /** Same endpoint/credential shape for every webhook receiver: never redirect or embed secrets. */
    public static boolean configured(String url, String token) {
        try {
            URI uri = URI.create(url);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getFragment() == null
                    && uri.getPath() != null
                    && !uri.getPath().isEmpty()
                    && token != null
                    && token.length() >= 32
                    && token.length() <= 1000
                    && token.matches("[A-Za-z0-9._~+/-]+=*");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public record Response(int statusCode, byte[] body) {
        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    public Response post(
            String url,
            String token,
            Duration timeout,
            byte[] payload,
            Map<String, String> headers)
            throws IOException, InterruptedException, TimeoutException, ExecutionException {
        if (!requests.tryAcquire()) {
            throw new BusinessException(busyCode, busyMessage, HttpStatus.TOO_MANY_REQUESTS);
        }
        try {
            var builder =
                    HttpRequest.newBuilder(URI.create(url))
                            .timeout(timeout)
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json");
            headers.forEach(builder::header);
            var future =
                    client.sendAsync(
                            builder.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build(),
                            ignored -> new BoundedResponseBody(MAX_RESPONSE_BYTES));
            try {
                HttpResponse<byte[]> response =
                        future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                return new Response(response.statusCode(), response.body());
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (TimeoutException timeoutFailure) {
                future.cancel(true);
                throw timeoutFailure;
            }
        } finally {
            requests.release();
        }
    }
}
