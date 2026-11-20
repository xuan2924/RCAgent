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
import java.util.function.BiFunction;
import java.io.IOException;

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
        var listType=json.getTypeFactory().constructCollectionType(List.class,type);
        consumeDecoded(records,topic,(payload,rejections) -> json.readValue(payload,listType),validate,store,
                (payload,reason) -> Objects.requireNonNullElse(payload,"null"));
    }
    @FunctionalInterface
    public interface Decoder<P,T> { List<T> decode(P payload) throws IOException; }
    public <T> void consumeBinary(List<ConsumerRecord<String,byte[]>> records,String topic,Decoder<byte[],T> decoder,
                                 Consumer<List<T>> validate,Consumer<List<T>> store) {
        consumeDecoded(records,topic,(payload,rejections) -> decoder.decode(payload),validate,store,this::binaryQuarantine);
    }
    record Rejection(int pointIndex,String reason) {}
    @FunctionalInterface
    interface PartialDecoder<P,T> { List<T> decode(P payload,List<Rejection> rejections) throws IOException; }
    <T> void consumeBinary(List<ConsumerRecord<String,byte[]>> records,String topic,PartialDecoder<byte[],T> decoder,Consumer<List<T>> store) {
        consumeDecoded(records,topic,decoder,rows -> {},store,this::binaryQuarantine);
    }
    private <P,T> void consumeDecoded(List<ConsumerRecord<String,P>> records,String topic,PartialDecoder<P,T> decoder,
                                     Consumer<List<T>> validate,Consumer<List<T>> store,BiFunction<P,String,String> quarantine) {
        var batch=new ArrayList<T>();
        for (var record:records) {
            String key=record.topic()+":"+record.partition()+":"+record.offset();
            var rejections=new ArrayList<Rejection>();
            try {
                if (record.value()==null) throw new BusinessException("INVALID_BATCH","空批次",HttpStatus.BAD_REQUEST);
                List<T> entries=decoder.decode(record.value(),rejections);
                validate.accept(entries);
                batch.addAll(entries);
            } catch (IOException | BusinessException invalid) {
                String reason=invalid instanceof BusinessException business?business.code():"INVALID_ENCODING";
                confirmed(topic+".invalid",key,quarantine.apply(record.value(),reason));
                continue;
            }
            // Address the original point by record coordinates and ordinal instead of duplicating the whole payload.
            for (var item:rejections) {
                String body=json.createObjectNode().put("pointIndex",item.pointIndex()).put("reason",item.reason()).toString();
                confirmed(topic+".invalid",key+":"+item.pointIndex(),body);
            }
        }
        store.accept(batch); // Storage exceptions escape: no acknowledgement before durable insertion.
    }
    private String binaryQuarantine(byte[] payload,String reason) {
        int length=payload==null?0:payload.length;
        // Even a producer bypassing the Collector limit cannot create an oversized quarantine record.
        byte[] retained=payload==null?new byte[0]:Arrays.copyOf(payload,Math.min(length,OtlpValues.MAX_BYTES));
        try {
            return json.writeValueAsString(Map.of("encoding","otlp_proto_base64","reason",reason,"payload",Base64.getEncoder().encodeToString(retained),
                    "byteLength",length,"truncated",length>retained.length,"tombstone",payload==null));
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode binary quarantine envelope",failure);
        }
    }
    private void confirmed(String topic,String key,String value) {
        try { kafka.send(topic,key,value).get(5,TimeUnit.SECONDS); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("INGESTION_INTERRUPTED","接入被中断，请保持事件标识和内容不变后重试",HttpStatus.SERVICE_UNAVAILABLE);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | org.apache.kafka.common.KafkaException | org.springframework.kafka.KafkaException e) {
            throw new BusinessException("INGESTION_UNCERTAIN","Kafka 未确认，请保持事件标识和内容不变后重试",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
