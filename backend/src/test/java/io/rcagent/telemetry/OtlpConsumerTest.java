package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.rcagent.common.BusinessException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OtlpConsumerTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    @SuppressWarnings("unchecked") private final KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
    private final LogStore logs=mock(LogStore.class);
    private final MetricStore metrics=mock(MetricStore.class);
    private final SpanStore spans=mock(SpanStore.class);
    private final OtlpConsumer consumer=new OtlpConsumer(new KafkaBatches(kafka,json),new OtlpDecoder(json),new OtlpProperties("otlp.logs","otlp.metrics","otlp.spans"),
            new LogIngestion(entries -> {},validators.getValidator()),new MetricIngestion(entries -> {},validators.getValidator()),new SpanIngestion(entries -> {},validators.getValidator()),logs,metrics,spans);
    @AfterEach void close() { validators.close(); }
    private byte[] log() {
        var resource=Resource.newBuilder().addAttributes(KeyValue.newBuilder().setKey("service.name").setValue(AnyValue.newBuilder().setStringValue("orders")))
                .addAttributes(KeyValue.newBuilder().setKey("service.instance.id").setValue(AnyValue.newBuilder().setStringValue("one")));
        return ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource).addScopeLogs(ScopeLogs.newBuilder()
                .addLogRecords(LogRecord.newBuilder().setTimeUnixNano(1767225600123456789L).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("timeout"))))).build().toByteArray();
    }
    @Test void confirmsBinaryQuarantineBeforeStoringAnyValidRecords() throws Exception {
        byte[] invalid={(byte)0xff};
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,log()),new ConsumerRecord<String,byte[]>("otlp.logs",0,2,null,invalid));
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("unavailable")));
        assertThatThrownBy(() -> consumer.logs(records)).isInstanceOf(BusinessException.class); verifyNoInteractions(logs);
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.logs(records);
        verify(logs).append(argThat(entries -> entries.size()==1 && entries.getFirst().severity().equals("ERROR")));
        var body=ArgumentCaptor.forClass(String.class);
        verify(kafka,times(2)).send(eq("otlp.logs.invalid"),eq("otlp.logs:0:2"),body.capture());
        var envelope=json.readTree(body.getValue());
        assertThat(envelope.path("reason").asText()).isEqualTo("INVALID_ENCODING");
        assertThat(Base64.getDecoder().decode(envelope.path("payload").asText())).isEqualTo(invalid);
        assertThat(envelope.path("truncated").asBoolean()).isFalse();
    }
    @Test void storageFailureEscapesWithoutPoisonQuarantine() {
        doThrow(new IllegalStateException("storage unavailable")).when(logs).append(anyList());
        assertThatThrownBy(() -> consumer.logs(List.of(new ConsumerRecord<>("otlp.logs",0,1,null,log())))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(kafka);
    }
    @Test void oversizeQuarantineIsBoundedAndExplicitlyMarkedAsTruncated() throws Exception {
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.logs(List.of(new ConsumerRecord<>("otlp.logs",0,3,null,new byte[OtlpValues.MAX_BYTES+1])));
        var body=ArgumentCaptor.forClass(String.class); verify(kafka).send(eq("otlp.logs.invalid"),eq("otlp.logs:0:3"),body.capture());
        var envelope=json.readTree(body.getValue());
        assertThat(envelope.path("truncated").asBoolean()).isTrue();
        assertThat(envelope.path("byteLength").asInt()).isEqualTo(OtlpValues.MAX_BYTES+1);
        assertThat(body.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(900000);
    }
    @Test void emptyProtocolRequestsContainNoInventedObservation() {
        consumer.metrics(List.of(new ConsumerRecord<>("otlp.metrics",0,1,null,new byte[0])));
        consumer.spans(List.of(new ConsumerRecord<>("otlp.spans",0,1,null,new byte[0])));
        verify(metrics).append(List.of()); verify(spans).append(List.of()); verifyNoInteractions(kafka);
    }
}
