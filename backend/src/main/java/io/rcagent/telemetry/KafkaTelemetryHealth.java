package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Bounded read-only snapshot, not readiness or a promise of complete retained history. */
@Service
public class KafkaTelemetryHealth {
    record Target(String topic,String group) {}
    public record Partition(String topic,int partition,Long committed,long earliest,long latest,Long lag,boolean invalid) {}
    public record Snapshot(List<Partition> partitions,String consistency) {}
    private final Supplier<Admin> clients;
    private final List<Target> targets;
    @org.springframework.beans.factory.annotation.Autowired
    public KafkaTelemetryHealth(KafkaAdmin admin,TelemetryProperties telemetry,OtlpProperties otlp) {
        this(() -> Admin.create(admin.getConfigurationProperties()),List.of(
                new Target(telemetry.logTopic(),"rcagent-logs-v1"),new Target(telemetry.metricTopic(),"rcagent-metrics-v1"),
                new Target(telemetry.spanTopic(),"rcagent-spans-v1"),new Target(otlp.logTopic(),"rcagent-otlp-logs-v1"),
                new Target(otlp.metricTopic(),"rcagent-otlp-metrics-v1"),new Target(otlp.spanTopic(),"rcagent-otlp-spans-v1")));
    }
    KafkaTelemetryHealth(Supplier<Admin> clients,List<Target> targets) { this.clients=clients; this.targets=List.copyOf(targets); }
    public Snapshot snapshot() {
        try(Admin client=clients.get()) {
            var names=targets.stream().flatMap(t -> java.util.stream.Stream.of(t.topic(),t.topic()+".invalid")).toList();
            var descriptions=client.describeTopics(names,new DescribeTopicsOptions().timeoutMs(3000)).allTopicNames().get(4,TimeUnit.SECONDS);
            var latestRequest=new HashMap<TopicPartition,OffsetSpec>();
            var earliestRequest=new HashMap<TopicPartition,OffsetSpec>();
            descriptions.values().forEach(topic -> topic.partitions().forEach(p -> {
                var key=new TopicPartition(topic.name(),p.partition());
                latestRequest.put(key,OffsetSpec.latest()); earliestRequest.put(key,OffsetSpec.earliest());
            }));
            var latestFuture=client.listOffsets(latestRequest,new ListOffsetsOptions().timeoutMs(3000)).all();
            var earliestFuture=client.listOffsets(earliestRequest,new ListOffsetsOptions().timeoutMs(3000)).all();
            var latest=latestFuture.get(4,TimeUnit.SECONDS); var earliest=earliestFuture.get(4,TimeUnit.SECONDS);
            var rows=new ArrayList<Partition>();
            for(var target:targets) {
                var committed=client.listConsumerGroupOffsets(target.group(),new ListConsumerGroupOffsetsOptions().timeoutMs(3000))
                        .partitionsToOffsetAndMetadata().get(4,TimeUnit.SECONDS);
                for(String name:List.of(target.topic(),target.topic()+".invalid")) {
                    for(var p:descriptions.get(name).partitions()) {
                        var key=new TopicPartition(name,p.partition());
                        long end=latest.get(key).offset(),begin=earliest.get(key).offset();
                        Long offset=committed.containsKey(key)?committed.get(key).offset():null;
                        rows.add(new Partition(name,p.partition(),offset,begin,end,offset==null?null:Math.max(0,end-offset),name.endsWith(".invalid")));
                    }
                }
            }
            return new Snapshot(List.copyOf(rows),"INDEPENDENT_BROKER_SNAPSHOTS; invalid offsets are watermarks, not exact message counts");
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException("KAFKA_HEALTH_INTERRUPTED","消费健康查询已中断",HttpStatus.SERVICE_UNAVAILABLE);
        } catch(java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | org.apache.kafka.common.KafkaException failure) {
            throw new BusinessException("KAFKA_HEALTH_UNAVAILABLE","Kafka消费健康暂不可用",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
