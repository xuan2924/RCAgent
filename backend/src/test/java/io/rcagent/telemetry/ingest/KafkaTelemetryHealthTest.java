package io.rcagent.telemetry.ingest;

import org.junit.jupiter.api.Test;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.*;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class KafkaTelemetryHealthTest {
    @Test void reportsLagAndDeadLetterWatermarksWithoutInventingUncommittedLag() {
        var admin=mock(Admin.class,RETURNS_DEEP_STUBS);
        var partition=new TopicPartitionInfo(0,Node.noNode(),List.of(),List.of());
        var topic=new TopicPartition("signal",0); var invalid=new TopicPartition("signal.invalid",0);
        when(admin.describeTopics(anyCollection(),any(DescribeTopicsOptions.class)).allTopicNames()).thenReturn(KafkaFuture.completedFuture(Map.of(
                "signal",new TopicDescription("signal",false,List.of(partition)),
                "signal.invalid",new TopicDescription("signal.invalid",false,List.of(partition)))));
        var offsets=Map.of(topic,new ListOffsetsResult.ListOffsetsResultInfo(12,0,Optional.empty()),
                invalid,new ListOffsetsResult.ListOffsetsResultInfo(3,0,Optional.empty()));
        when(admin.listOffsets(anyMap(),any(ListOffsetsOptions.class)).all()).thenReturn(KafkaFuture.completedFuture(offsets));
        when(admin.listConsumerGroupOffsets(eq("group"),any(ListConsumerGroupOffsetsOptions.class)).partitionsToOffsetAndMetadata())
                .thenReturn(KafkaFuture.completedFuture(Map.of(topic,new OffsetAndMetadata(8))));
        var result=new KafkaTelemetryHealth(() -> admin,List.of(new KafkaTelemetryHealth.Target("signal","group"))).snapshot();
        assertThat(result.partitions().getFirst().lag()).isEqualTo(4);
        assertThat(result.partitions().getLast().lag()).isNull();
        assertThat(result.partitions().getLast().latest()).isEqualTo(3);
        verify(admin).close();
    }
}
