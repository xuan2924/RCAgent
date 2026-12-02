package io.rcagent.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.auth.SessionController;
import io.rcagent.common.ApiErrors;
import io.rcagent.task.TaskService;
import java.io.ByteArrayOutputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Real embedded Tomcat: an oversized multipart upload surfaces ATTACHMENT_TOO_LARGE, not Spring's generic multipart error. */
class AttachmentUploadLimitHttpTest {
    static final String HASH = new BCryptPasswordEncoder(4).encode("pw-o");
    static final ObjectMapper JSON = new ObjectMapper();

    // Deliberately not @Configuration: RcAgentApplication's component scan covers io.rcagent test classes,
    // and a scanned attachmentMapper @Bean would collide with the real MyBatis mapper in ApplicationWiringTest.
    @Import({SecurityConfig.class, SessionController.class, AttachmentController.class, AttachmentService.class, ApiErrors.class})
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class,
        ErrorMvcAutoConfiguration.class, MultipartAutoConfiguration.class,
        SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class})
    static class Minimal {
        @Bean AttachmentMapper attachmentMapper() { return Mockito.mock(AttachmentMapper.class); }
        @Bean TaskService taskService() { return Mockito.mock(TaskService.class); }
    }

    static JsonNode csrf(HttpClient http, String base) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create(base + "/api/session/csrf")).GET().build(), BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    @Test void uploadOverOneMebibyteReturnsExplicitAttachmentTooLarge() throws Exception {
        var http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        try (var app = new SpringApplicationBuilder(Minimal.class).web(WebApplicationType.SERVLET).run(
                "--server.port=0", "--server.servlet.session.cookie.secure=false",
                "--rcagent.auth.accounts[0].username=operator1", "--rcagent.auth.accounts[0].password-hash=" + HASH,
                "--rcagent.auth.accounts[0].role=OPERATOR")) {
            String base = "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
            JsonNode token = csrf(http, base);
            var login = http.send(HttpRequest.newBuilder(URI.create(base + "/api/session/login"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header(token.get("headerName").asText(), token.get("token").asText())
                    .POST(BodyPublishers.ofString("username=operator1&password=pw-o")).build(), BodyHandlers.ofString());
            assertThat(login.statusCode()).isEqualTo(204);
            token = csrf(http, base); // CSRF token rotates on login

            byte[] content = new byte[AttachmentService.MAX_BYTES + 1];
            Arrays.fill(content, (byte) 'a');
            String boundary = "rcagent-" + UUID.randomUUID();
            var body = new ByteArrayOutputStream();
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"big.log\"\r\n"
                    + "Content-Type: text/plain\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            body.write(content);
            body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));

            var upload = http.send(HttpRequest.newBuilder(URI.create(base + "/api/tasks/" + UUID.randomUUID() + "/attachments"))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header(token.get("headerName").asText(), token.get("token").asText())
                    .POST(BodyPublishers.ofByteArray(body.toByteArray())).build(), BodyHandlers.ofString());

            assertThat(upload.statusCode()).as(upload.body()).isEqualTo(413);
            assertThat(upload.body()).contains("\"code\":\"ATTACHMENT_TOO_LARGE\"");
            verifyNoInteractions(app.getBean(AttachmentMapper.class));
        }
    }
}
