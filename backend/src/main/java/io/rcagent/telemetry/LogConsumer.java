package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
public class LogConsumer {
    private final ObjectMapper json;
    private final LogIngestion ingestion;
    private final LogStore store;
    private final KafkaTemplate<String,String> kafka;
    private final TelemetryProperties config;
    public LogConsumer(ObjectMapper json,LogIngestion ingestion,LogStore store,@org.springframework.beans.factory.annotation.Qualifier("telemetryKafkaTemplate") KafkaTemplate<String,String> kafka,TelemetryProperties config) {
        this.json=json; this.ingestion=ingestion; this.store=store; this.kafka=kafka; this.config=config;
    }
    @KafkaListener(topics="${rcagent.telemetry.log-topic}",groupId="rcagent-logs-v1",containerFactory="logsContainerFactory",concurrency="2")
    public void consume(List<ConsumerRecord<String,String>> records) throws Exception {
        var batch=new ArrayList<LogEntry>();
        for (var record:records) {
            try {
                if (record.value()==null) throw new BusinessException("INVALID_BATCH","空批次",HttpStatus.BAD_REQUEST);
                List<LogEntry> entries=json.readValue(record.value(),new TypeReference<>() {});
                ingestion.validate(entries);
                batch.addAll(entries);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | BusinessException invalid) {
                // The original record is quarantined, never written to application logs. Ack only after broker confirmation.
                try {
                    kafka.send(config.logTopic()+".invalid",record.topic()+":"+record.partition()+":"+record.offset(),Objects.requireNonNullElse(record.value(),"null"))
                            .get(5,TimeUnit.SECONDS);
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
            }
        }
        store.append(batch); // Failure escapes; batch offset must not advance before durable insert.
    }
}
