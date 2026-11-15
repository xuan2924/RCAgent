package io.rcagent.telemetry;

import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpanConsumerTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void preservesNanosecondsAndQuarantinesBadIdentifiersButNotStorageFailures() throws Exception {
        var json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        @SuppressWarnings("unchecked") KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
        when(kafka.send(eq("spans.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        var store=mock(SpanStore.class);
        var config=new TelemetryProperties(URI.create("http://localhost:8123/"),"test","test","logs","metrics","spans");
        var consumer=new SpanConsumer(new KafkaBatches(kafka,json),new SpanIngestion(spans -> {},validators.getValidator()),store,config);
        var sample=new TraceSpan("00000000000000000000000000000001","0000000000000001",null,"orders","one","checkout",SpanKind.SERVER,
                Instant.parse("2026-01-01T00:00:00.123456789Z"),Instant.parse("2026-01-01T00:00:00.123456790Z"),SpanStatus.OK,"",Map.of());
        String encoded=json.writeValueAsString(List.of(sample));
        var records=List.of(new ConsumerRecord<String,String>("spans",0,1,"trace",encoded));
        consumer.consume(records); verify(store).append(List.of(sample));
        doThrow(new IllegalStateException("storage unavailable")).when(store).append(List.of(sample));
        assertThatThrownBy(() -> consumer.consume(records)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(kafka);
        String invalid=encoded.replace("\"spanId\":\"0000000000000001\"","\"spanId\":\"0000000000000000\"");
        consumer.consume(List.of(new ConsumerRecord<>("spans",0,2,"trace",invalid)));
        verify(kafka).send("spans.invalid","spans:0:2",invalid);
    }
}
