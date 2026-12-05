package io.rcagent.agent.model;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Single long-lived Spring RestClient with one JDK HTTP client (and therefore one connection pool)
 * for every model call. Request bytes, response bytes and timeouts stay bounded; http:// private
 * gateways are accepted, HTTPS is not forced. URLs with embedded credentials are rejected.
 */
public final class RestModelTransport implements ModelTransport {
    static final int MAX_REQUEST_BYTES = 1024 * 1024;
    static final int MAX_RESPONSE_BYTES = 256 * 1024;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private final RestClient client;

    /** Production constructor: exactly one client instance per application context. */
    public RestModelTransport(ModelProperties properties) {
        this(buildClient());
    }

    RestModelTransport(RestClient client) {
        this.client = client;
    }

    @Override
    public String chat(ModelEndpoint endpoint, String requestJson) {
        byte[] body = requestJson.getBytes(StandardCharsets.UTF_8);
        if (body.length > MAX_REQUEST_BYTES)
            throw ModelCallException.semanticFailure("MODEL_REQUEST_LIMIT");
        URI uri = endpointUri(endpoint.baseUrl());
        try {
            return client.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + endpoint.apiKey())
                    .body(body)
                    .exchange(
                            (request, response) -> {
                                int status = response.getStatusCode().value();
                                if (status < 200 || status >= 300) {
                                    // The body is closed unread: provider text is untrusted and may
                                    // contain request data, so it never reaches an exception or log.
                                    if (status == 408 || status == 429 || status >= 500)
                                        throw ModelCallException.transientFailure(
                                                "MODEL_PROVIDER_FAILED");
                                    throw ModelCallException.semanticFailure(
                                            "MODEL_PROVIDER_FAILED");
                                }
                                return readLimited(response.getBody());
                            });
        } catch (ModelCallException classified) {
            throw classified;
        } catch (ResourceAccessException transportFailure) {
            if (interrupted(transportFailure) || Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
                throw ModelCallException.semanticFailure("AGENT_INTERRUPTED");
            }
            throw ModelCallException.transientFailure("MODEL_TRANSPORT_FAILED");
        } catch (RuntimeException unexpected) {
            throw ModelCallException.semanticFailure("MODEL_PROVIDER_FAILED");
        }
    }

    private static String readLimited(InputStream input) throws IOException {
        var buffer = new ByteArrayOutputStream(8 * 1024);
        var chunk = new byte[8 * 1024];
        int total = 0;
        int read;
        while ((read = input.read(chunk)) != -1) {
            total += read;
            if (total > MAX_RESPONSE_BYTES)
                throw ModelCallException.semanticFailure("MODEL_RESPONSE_LIMIT");
            buffer.write(chunk, 0, read);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static URI endpointUri(String baseUrl) {
        URI base;
        try {
            base = URI.create(baseUrl);
        } catch (IllegalArgumentException invalid) {
            throw ModelCallException.semanticFailure("MODEL_ENDPOINT_INVALID");
        }
        String scheme = base.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)
                || base.getHost() == null
                || base.getRawUserInfo() != null
                || base.getRawQuery() != null
                || base.getRawFragment() != null) {
            throw ModelCallException.semanticFailure("MODEL_ENDPOINT_INVALID");
        }
        String normalized = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            return URI.create(normalized + "/chat/completions");
        } catch (IllegalArgumentException invalid) {
            throw ModelCallException.semanticFailure("MODEL_ENDPOINT_INVALID");
        }
    }

    private static boolean interrupted(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException) return true;
        }
        return false;
    }

    private static RestClient buildClient() {
        HttpClient http =
                HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        var requestFactory = new JdkClientHttpRequestFactory(http);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
