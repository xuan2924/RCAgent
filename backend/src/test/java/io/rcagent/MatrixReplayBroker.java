package io.rcagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.telemetry.logs.ClickHouseLogs;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import io.rcagent.telemetry.logs.LogEntry;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

/** Kill the consumer boundary after ClickHouse acknowledges and before committing its offset. */
final class MatrixReplayBroker implements AutoCloseable {
    final KafkaProducer<String,String> producer; final String brokers; final ClickHouseLogs logs;final ClickHouseTransport ch;final ObjectMapper json;
    final TopicPartition partition=new TopicPartition("matrix-logs",0);
    MatrixReplayBroker(String brokers,ClickHouseTransport ch,ObjectMapper json) {
        this.brokers=brokers;this.ch=ch;this.json=json;logs=new ClickHouseLogs(ch,json);
        producer=new KafkaProducer<>(Map.of("bootstrap.servers",brokers,"acks","all"),new StringSerializer(),new StringSerializer());
    }
    long replay(int iteration)throws Exception {
        var entry=new LogEntry(UUID.randomUUID(),Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS),"matrix","test","INFO","synthetic",null,null);
        var message=producer.send(new ProducerRecord<>(partition.topic(),0,"matrix",json.writeValueAsString(entry))).get(15,TimeUnit.SECONDS);
        for(int attempt=0;attempt<2;attempt++) try(var consumer=new KafkaConsumer<String,String>(Map.of("bootstrap.servers",brokers,"group.id","matrix-replay","enable.auto.commit",false,"auto.offset.reset","earliest"),new StringDeserializer(),new StringDeserializer())) {
            consumer.assign(List.of(partition)); var records=consumer.poll(Duration.ofSeconds(12));assertThat(records.count()).isOne();var record=records.iterator().next();assertThat(record.offset()).isEqualTo(message.offset());
            logs.append(List.of(json.readValue(record.value(),LogEntry.class))); if(attempt==1) consumer.commitSync(Duration.ofSeconds(10));
        }
        long n=Long.parseLong(ch.query("SELECT count() FROM logs FINAL WHERE service='matrix' FORMAT TabSeparatedRaw",Map.of()).trim());assertThat(n).isEqualTo(iteration+1);return n;
    }
    public void close(){producer.close(Duration.ofSeconds(5));}
}
