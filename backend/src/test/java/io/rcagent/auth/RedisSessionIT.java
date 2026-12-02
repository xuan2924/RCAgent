package io.rcagent.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.session.SessionAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.GenericContainer;

/** Real disposable Redis: a login created by one application instance stays valid for the next one. */
class RedisSessionIT {
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7.4.2-alpine").withExposedPorts(6379);
    static final String HASH = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode("pw-v");
    static final ObjectMapper JSON = new ObjectMapper();

    @BeforeAll static void start() { redis.start(); }
    @AfterAll static void stop() { redis.stop(); }

    @Configuration
    @Import({SecurityConfig.class, SessionController.class})
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class,
        ErrorMvcAutoConfiguration.class, SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class,
        RedisAutoConfiguration.class, SessionAutoConfiguration.class})
    static class Minimal {}

    static ConfigurableApplicationContext application() {
        return new SpringApplicationBuilder(Minimal.class).web(WebApplicationType.SERVLET).run(
            "--server.port=0", "--server.servlet.session.cookie.secure=false",
            "--spring.data.redis.host=" + redis.getHost(), "--spring.data.redis.port=" + redis.getMappedPort(6379),
            "--rcagent.auth.accounts[0].username=viewer1", "--rcagent.auth.accounts[0].password-hash=" + HASH,
            "--rcagent.auth.accounts[0].role=VIEWER");
    }

    static String send(HttpClient http, ConfigurableApplicationContext app, String method, String path, String body, String csrfHeader, String csrf) throws Exception {
        var port = app.getEnvironment().getProperty("local.server.port");
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (body != null) builder.header("Content-Type", "application/x-www-form-urlencoded");
        if (csrfHeader != null) builder.header(csrfHeader, csrf);
        var response = http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString());
        return response.statusCode() + "|" + response.body();
    }

    @Test void loginSurvivesBackendRestart() throws Exception {
        var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        try (var first = application()) {
            var csrfResponse = send(http, first, "GET", "/api/session/csrf", null, null, null);
            var csrf = JSON.readTree(csrfResponse.substring(csrfResponse.indexOf('|') + 1));
            assertThat(send(http, first, "POST", "/api/session/login", "username=viewer1&password=pw-v",
                csrf.get("headerName").asText(), csrf.get("token").asText())).startsWith("204");
            assertThat(send(http, first, "GET", "/api/session", null, null, null)).startsWith("200|").contains("viewer1");
        }
        try (var second = application()) {
            assertThat(send(http, second, "GET", "/api/session", null, null, null)).startsWith("200|").contains("viewer1");
        }
    }

    @Test void anonymousClientIsStillRejected() throws Exception {
        var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        try (var app = application()) {
            assertThat(send(http, app, "GET", "/api/session", null, null, null)).startsWith("401|");
        }
    }
}
