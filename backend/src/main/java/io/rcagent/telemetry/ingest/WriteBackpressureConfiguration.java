package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.storage.ClickHouseV2;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;

/** Binds one pause/resume gate per OTLP signal so a slow signal cannot stop the others. */
@Configuration
public class WriteBackpressureConfiguration {
    @Bean WriteBackpressure writeBackpressure(KafkaListenerEndpointRegistry registry, ClickHouseV2 clickhouse) {
        var consumers = new EnumMap<WriteBackpressure.Signal, WriteBackpressure.Pausable>(WriteBackpressure.Signal.class);
        consumers.put(WriteBackpressure.Signal.LOGS, pausable(registry, OtlpConsumer.LOG_GROUP));
        consumers.put(WriteBackpressure.Signal.METRICS, pausable(registry, OtlpConsumer.METRIC_GROUP));
        consumers.put(WriteBackpressure.Signal.SPANS, pausable(registry, OtlpConsumer.SPAN_GROUP));
        return new WriteBackpressure(consumers, Duration.ofSeconds(2), System::nanoTime, clickhouse::ping);
    }

    private static WriteBackpressure.Pausable pausable(KafkaListenerEndpointRegistry registry, String group) {
        return new WriteBackpressure.Pausable() {
            @Override public void pause() { matching(registry, group).forEach(MessageListenerContainer::pause); }
            @Override public void resume() { matching(registry, group).forEach(MessageListenerContainer::resume); }
        };
    }

    private static java.util.stream.Stream<MessageListenerContainer> matching(KafkaListenerEndpointRegistry registry, String group) {
        return registry.getListenerContainers().stream().filter(c -> group.equals(c.getGroupId()));
    }

    @Bean ProbeScheduler writeBackpressureProbe(WriteBackpressure gate) { return new ProbeScheduler(gate); }

    public static final class ProbeScheduler {
        private final WriteBackpressure gate;
        ProbeScheduler(WriteBackpressure gate) { this.gate = gate; }
        @Scheduled(fixedDelay = 2000) public void probe() { gate.probe(); }
    }
}
