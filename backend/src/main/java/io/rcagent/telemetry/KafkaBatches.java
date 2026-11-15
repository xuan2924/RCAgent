package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Qualifier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Shared bounded publication, validation/quarantine and durable batch-store ordering for all signals. */
@Component
public class KafkaBatches {
    private final KafkaTemplate<String,String> kafka;
    private final ObjectMapper json;
    public KafkaBatches(@Qualifier("telemetryKafkaTemplate") KafkaTemplate<String,String> kafka,ObjectMapper json) { this.kafka=kafka; this.json=json; }
    public void publish(String topic,String key,List<?> values) {
        try {
            String value=json.writeValueAsString(values);
            if (value.getBytes(StandardCharsets.UTF_8).length>900000)
                throw new BusinessException("BATCH_TOO_LARGE","编码后的观测批次过大",HttpStatus.PAYLOAD_TOO_LARGE);
            confirmed(topic,key,value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("INGESTION_ENCODING_FAILED","观测数据编码失败",HttpStatus.BAD_REQUEST);
        }
    }
    public <T> void consume(List<ConsumerRecord<String,String>> records,String topic,Class<T> type,
                           Consumer<List<T>> validate,Consumer<List<T>> store) {
        var batch=new ArrayList<T>();
        var listType=json.getTypeFactory().constructCollectionType(List.class,type);
        for (var record:records) {
            try {
                if (record.value()==null) throw new BusinessException("INVALID_BATCH","空批次",HttpStatus.BAD_REQUEST);
                List<T> entries=json.readValue(record.value(),listType);
                validate.accept(entries);
                batch.addAll(entries);
            } catch (com.fasterxml.jackson.core.JsonProcessingException | BusinessException invalid) {
                confirmed(topic+".invalid",record.topic()+":"+record.partition()+":"+record.offset(),Objects.requireNonNullElse(record.value(),"null"));
            }
        }
        store.accept(batch); // Storage exceptions escape: no acknowledgement before durable insertion.
    }
    private void confirmed(String topic,String key,String value) {
        try { kafka.send(topic,key,value).get(5,TimeUnit.SECONDS); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("INGESTION_INTERRUPTED","接入被中断，请使用相同 eventId 重试",HttpStatus.SERVICE_UNAVAILABLE);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | org.apache.kafka.common.KafkaException | org.springframework.kafka.KafkaException e) {
            throw new BusinessException("INGESTION_UNCERTAIN","Kafka 未确认，请使用相同 eventId 重试",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
