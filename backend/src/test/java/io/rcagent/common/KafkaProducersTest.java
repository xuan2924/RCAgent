package io.rcagent.common;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import static org.assertj.core.api.Assertions.*;

class KafkaProducersTest {
    @Test void telemetryCannotShareTheDiagnosticProducerBuffer() {
        new ApplicationContextRunner().withUserConfiguration(KafkaProducers.class)
            .withBean(KafkaProperties.class,KafkaProperties::new).run(context -> {
                assertThat(context).hasNotFailed();
                var diagnosis=context.getBean("diagnosisKafkaTemplate",KafkaTemplate.class).getProducerFactory();
                var telemetry=context.getBean("telemetryKafkaTemplate",KafkaTemplate.class).getProducerFactory();
                assertThat(diagnosis).isNotSameAs(telemetry);
                assertThat(diagnosis.getConfigurationProperties().get("buffer.memory")).isEqualTo(4L*1024*1024);
                assertThat(telemetry.getConfigurationProperties().get("buffer.memory")).isEqualTo(32L*1024*1024);
            }); // No Kafka producer/socket is created: no send is performed.
    }
}
