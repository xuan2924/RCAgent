package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.storage.ClickHouseV2;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.scheduling.annotation.Scheduled;

/** Binds the pause/resume gate to the OTLP listener containers only and probes ClickHouse while paused. */
@Configuration
public class WriteBackpressureConfiguration {
    private static final String GROUP_PREFIX = "rcagent-otlp-";

    @Bean WriteBackpressure writeBackpressure(KafkaListenerEndpointRegistry registry, ClickHouseV2 clickhouse) {
        return new WriteBackpressure(new WriteBackpressure.Pausable() {
            @Override public void pause() { otlp(registry).forEach(org.springframework.kafka.listener.MessageListenerContainer::pause); }
            @Override public void resume() { otlp(registry).forEach(org.springframework.kafka.listener.MessageListenerContainer::resume); }
        }, Duration.ofSeconds(2), System::nanoTime, clickhouse::ping);
    }

    private static java.util.stream.Stream<org.springframework.kafka.listener.MessageListenerContainer> otlp(KafkaListenerEndpointRegistry registry) {
        return registry.getListenerContainers().stream().filter(c -> c.getGroupId() != null && c.getGroupId().startsWith(GROUP_PREFIX));
    }

    @Bean ProbeScheduler writeBackpressureProbe(WriteBackpressure gate) { return new ProbeScheduler(gate); }

    public static final class ProbeScheduler {
        private final WriteBackpressure gate;
        ProbeScheduler(WriteBackpressure gate) { this.gate = gate; }
        @Scheduled(fixedDelay = 2000) public void probe() { gate.probe(); }
    }
}
