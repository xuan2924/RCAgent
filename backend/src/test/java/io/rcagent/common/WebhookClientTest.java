package io.rcagent.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** One client per adapter and endpoint validation shared by every webhook caller. */
class WebhookClientTest {
    HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void reusesOneHttpClientAcrossRequestsAndForwardsQueryParameters() throws Exception {
        var created = new AtomicInteger();
        var seenQuery = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/hook",
                exchange -> {
                    seenQuery.set(exchange.getRequestURI().getQuery());
                    exchange.sendResponseHeaders(204, -1);
                    exchange.close();
                });
        server.start();
        var client =
                new WebhookClient(
                        2,
                        "BUSY",
                        "busy",
                        () -> {
                            created.incrementAndGet();
                            return HttpClient.newBuilder().build();
                        });
        String url =
                "http://127.0.0.1:" + server.getAddress().getPort() + "/hook?access_token=abc";

        for (int attempt = 0; attempt < 2; attempt++) {
            var response =
                    client.post(
                            url,
                            "t".repeat(32),
                            Duration.ofSeconds(5),
                            "{}".getBytes(StandardCharsets.UTF_8),
                            Map.of());
            assertThat(response.statusCode()).isEqualTo(204);
        }

        assertThat(created)
                .as("connections are pooled; a new HttpClient per request defeats keep-alive")
                .hasValue(1);
        assertThat(seenQuery.get()).isEqualTo("access_token=abc");
    }

    @Test
    void endpointShapeAllowsQueryTokensButRejectsCredentialsInTheAuthority() {
        String token = "t".repeat(32);

        assertThat(WebhookClient.configured("https://oapi.example/hook?access_token=abc", token))
                .as("DingTalk/WeCom/Feishu style query tokens are valid")
                .isTrue();
        assertThat(WebhookClient.configured("https://user:secret@example/hook", token)).isFalse();
        assertThat(WebhookClient.configured("https://example/hook#fragment", token)).isFalse();
        assertThat(WebhookClient.configured("https://example", token)).isFalse();
        assertThat(WebhookClient.configured("ftp://example/hook", token)).isFalse();
        assertThat(WebhookClient.configured("https://example/hook", "short")).isFalse();
    }
}
