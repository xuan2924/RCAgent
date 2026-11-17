package io.rcagent.task;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class KafkaTaskNotification implements TaskNotification {
    private final KafkaTemplate<String, String> kafka;
    private final SchedulingProperties config;

    public KafkaTaskNotification(
            @org.springframework.beans.factory.annotation.Qualifier("diagnosisKafkaTemplate")
                    KafkaTemplate<String, String> kafka,
            SchedulingProperties config) {
        this.kafka = kafka;
        this.config = config;
    }

    public void send(UUID id) {
        try {
            kafka.send(config.topic(), id.toString(), id.toString()).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(
                    "PUBLISH_INTERRUPTED", "通知发布被中断", HttpStatus.SERVICE_UNAVAILABLE);
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException e) {
            throw new BusinessException(
                    "PUBLISH_UNCERTAIN", "通知未确认，将重试", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
