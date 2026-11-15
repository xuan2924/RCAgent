package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;

@Component
public class KafkaLogPublisher implements LogPublisher {
    private final KafkaTemplate<String,String> kafka;
    private final TelemetryProperties config;
    private final ObjectMapper json;
    public KafkaLogPublisher(@org.springframework.beans.factory.annotation.Qualifier("telemetryKafkaTemplate") KafkaTemplate<String,String> kafka, TelemetryProperties config, ObjectMapper json) { this.kafka=kafka; this.config=config; this.json=json; }
    public void publish(List<LogEntry> entries) {
        try {
            String value=json.writeValueAsString(entries);
            if (value.getBytes(StandardCharsets.UTF_8).length>900000)
                throw new BusinessException("BATCH_TOO_LARGE","编码后的日志批次过大",HttpStatus.PAYLOAD_TOO_LARGE);
            kafka.send(config.logTopic(), entries.getFirst().service(), value).get(5,TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("INGESTION_INTERRUPTED","接入被中断，请使用相同 eventId 重试",HttpStatus.SERVICE_UNAVAILABLE);
        } catch (com.fasterxml.jackson.core.JsonProcessingException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | org.apache.kafka.common.KafkaException | org.springframework.kafka.KafkaException e) {
            throw new BusinessException("INGESTION_UNCERTAIN","Kafka 未确认，请使用相同 eventId 重试",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
