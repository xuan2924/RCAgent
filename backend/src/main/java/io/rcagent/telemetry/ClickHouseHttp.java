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
    private final StorageAdmission admission;
    private final URI endpoint;
    @org.springframework.beans.factory.annotation.Autowired
    public ClickHouseHttp(TelemetryProperties config,StorageAdmission admission) {
        endpoint=config.clickhouseUrl();
        this.admission=admission;
        http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
        var factory=new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(8));
        client=RestClient.builder().requestFactory(factory).defaultHeader("X-ClickHouse-User",config.username())
                .defaultHeader("X-ClickHouse-Key",config.password()).build();
    }
    ClickHouseHttp(URI endpoint,RestClient client,StorageAdmission admission) {
        this.endpoint=endpoint; this.client=client; this.admission=admission; this.http=null;
    }
    public String query(String statement,Map<String,String> parameters) { return execute(statement,parameters,StorageAdmission.Access.READ); }
    public String insert(String statement) { return execute(statement,Map.of(),StorageAdmission.Access.WRITE); }
    private String execute(String statement,Map<String,String> parameters,StorageAdmission.Access access) {
        var url=new StringBuilder(endpoint.toString()).append("?database=rcagent&wait_end_of_query=1&max_execution_time=5&max_result_bytes=4194304&result_overflow_mode=throw");
        parameters.forEach((key,value) -> url.append("&param_").append(key).append('=').append(URLEncoder.encode(escaped(value),StandardCharsets.UTF_8)));
        try (var permit=admission.acquire(access)) {
            return client.post().uri(URI.create(url.toString())).contentType(org.springframework.http.MediaType.parseMediaType("text/plain;charset=UTF-8"))
                    .body(statement.getBytes(StandardCharsets.UTF_8)).exchange((request,response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) throw unavailable();
                byte[] body=response.getBody().readNBytes(8388609);
                if (body.length>8388608) throw unavailable();
                return new String(body,StandardCharsets.UTF_8);
            });
        } catch (org.springframework.web.client.RestClientException e) { throw unavailable(); }
    }
    @jakarta.annotation.PreDestroy public void close() { if (http!=null) http.shutdownNow(); }
    static String escaped(String value) {
        return value.replace("\\","\\\\").replace("\t","\\t").replace("\n","\\n").replace("\r","\\r").replace("\0","\\0");
    }
    private static BusinessException unavailable() { return new BusinessException("TELEMETRY_UNAVAILABLE","诊断数据存储不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE); }
}
