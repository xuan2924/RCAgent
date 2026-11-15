package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

@Component
public class ClickHouseHttp implements ClickHouseTransport {
    private final RestClient client;
    private final HttpClient http;
    private final java.util.concurrent.Semaphore capacity=new java.util.concurrent.Semaphore(6);
    private final URI endpoint;
    public ClickHouseHttp(TelemetryProperties config) {
        endpoint=config.clickhouseUrl();
        http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
        var factory=new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(8));
        client=RestClient.builder().requestFactory(factory).defaultHeader("X-ClickHouse-User",config.username())
                .defaultHeader("X-ClickHouse-Key",config.password()).build();
    }
    public String execute(String statement,Map<String,String> parameters) {
        var url=new StringBuilder(endpoint.toString()).append("?database=rcagent&wait_end_of_query=1&max_execution_time=5&max_result_bytes=4194304&result_overflow_mode=throw");
        parameters.forEach((key,value) -> url.append("&param_").append(key).append('=').append(URLEncoder.encode(escaped(value),StandardCharsets.UTF_8)));
        if (!capacity.tryAcquire()) throw new BusinessException("TELEMETRY_BUSY","诊断数据查询繁忙，请稍后重试",HttpStatus.TOO_MANY_REQUESTS);
        try {
            return client.post().uri(URI.create(url.toString())).body(statement).exchange((request,response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) throw unavailable();
                byte[] body=response.getBody().readNBytes(8388609);
                if (body.length>8388608) throw unavailable();
                return new String(body,StandardCharsets.UTF_8);
            });
        } catch (org.springframework.web.client.RestClientException e) { throw unavailable(); }
        finally { capacity.release(); }
    }
    @jakarta.annotation.PreDestroy public void close() { http.shutdownNow(); }
    static String escaped(String value) {
        return value.replace("\\","\\\\").replace("\t","\\t").replace("\n","\\n").replace("\r","\\r").replace("\0","\\0");
    }
    private static BusinessException unavailable() { return new BusinessException("TELEMETRY_UNAVAILABLE","诊断数据存储不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE); }
}
