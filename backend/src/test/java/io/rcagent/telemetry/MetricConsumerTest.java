package io.rcagent.telemetry;

import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricConsumerTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void metricsReuseBatchStorageOrderingAndPropagateFailure() throws Exception {
        var json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        @SuppressWarnings("unchecked") KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
        var store=mock(MetricStore.class);
        var config=new TelemetryProperties(URI.create("http://localhost:8123/"),"test","test","logs","metrics","spans");
        var consumer=new MetricConsumer(new KafkaBatches(kafka,json),new MetricIngestion(samples -> {},validators.getValidator()),store,config);
        var sample=new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","requests",MetricKind.COUNTER,"{request}",Map.of(),0.0);
        var records=List.of(new ConsumerRecord<String,String>("metrics",0,1,"orders",json.writeValueAsString(List.of(sample))));
        consumer.consume(records); verify(store).append(List.of(sample));
        doThrow(new IllegalStateException("storage unavailable")).when(store).append(List.of(sample));
        assertThatThrownBy(() -> consumer.consume(records)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(kafka); // Valid records are not incorrectly quarantined on storage failure.
    }
}
