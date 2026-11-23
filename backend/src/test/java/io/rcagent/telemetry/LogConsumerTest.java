package io.rcagent.telemetry;

import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class LogConsumerTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final LogStore store=mock(LogStore.class);
    @SuppressWarnings("unchecked") private final KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
    private final TelemetryProperties config=new TelemetryProperties(URI.create("http://localhost:8123/"),"test","test","logs","metrics","spans");
    @AfterEach void close() { validators.close(); }
    private LogConsumer consumer() { return new LogConsumer(new KafkaBatches(kafka,json),new LogIngestion(entries -> {},validators.getValidator()),store,config); }
    @Test void storageFailureEscapesSoTheContainerCannotAcknowledge() throws Exception {
        var entry=new LogEntry(UUID.randomUUID(),Instant.EPOCH,"orders","one","ERROR","timeout",null,null);
        var records=List.of(new ConsumerRecord<String,String>("logs",0,1,"orders",json.writeValueAsString(List.of(entry))));
        doThrow(new IllegalStateException("offline")).when(store).append(List.of(entry));
        assertThatThrownBy(() -> consumer().consume(records)).isInstanceOf(IllegalStateException.class);
        verify(store).append(List.of(entry));
    }
    @Test void poisonMessageMustReachQuarantineBeforeAcknowledgement() throws Exception {
        when(kafka.send("logs.invalid","logs:0:2","invalid-json")).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("offline")));
        assertThatThrownBy(() -> consumer().consume(List.of(new ConsumerRecord<>("logs",0,2,"orders","invalid-json"))))
                .isInstanceOf(io.rcagent.common.BusinessException.class).hasMessageContaining("Kafka 未确认");
        verifyNoInteractions(store);
    }
    @Test void unsupportedTimestampIsQuarantinedRatherThanBlockingStorageForever() throws Exception {
        var entry=new LogEntry(UUID.randomUUID(),Instant.MAX,"orders","one","INFO","ok",null,null);
        String payload=json.writeValueAsString(List.of(entry));
        when(kafka.send("logs.invalid","logs:0:4",payload)).thenReturn(CompletableFuture.completedFuture(null));
        consumer().consume(List.of(new ConsumerRecord<>("logs",0,4,"orders",payload)));
        verify(kafka).send("logs.invalid","logs:0:4",payload);
        verify(store).append(List.of());
    }
    @Test void batchWidthChangesStorageCallsNotTheDeliveredEntries() throws Exception {
        var records=new ArrayList<ConsumerRecord<String,String>>();
        var expected=new ArrayList<LogEntry>();
        for(int i=0;i<100;i++) {
            var entry=new LogEntry(new UUID(0,i+1),Instant.EPOCH,"orders","one","INFO","ok",null,null);
            expected.add(entry);
            records.add(new ConsumerRecord<>("logs",0,i,"orders",json.writeValueAsString(List.of(entry))));
        }
        for(int width:List.of(1,10,50)) {
            clearInvocations(store);
            var listener=consumer();
            for(int i=0;i<records.size();i+=width) listener.consume(records.subList(i,i+width));
            org.mockito.ArgumentCaptor<List<LogEntry>> batches=org.mockito.ArgumentCaptor.captor();
            verify(store,times(100/width)).append(batches.capture());
            assertThat(batches.getAllValues().stream().flatMap(List::stream).toList()).containsExactlyElementsOf(expected);
        }
    }
    @Test void aBatchIsWrittenInOneStorageCall() throws Exception {
        var entry=new LogEntry(UUID.randomUUID(),Instant.EPOCH,"orders","one","INFO","ok",null,null);
        var record=new ConsumerRecord<String,String>("logs",0,3,"orders",json.writeValueAsString(List.of(entry)));
        consumer().consume(List.of(record));
        verify(store,times(1)).append(List.of(entry));
    }
}
