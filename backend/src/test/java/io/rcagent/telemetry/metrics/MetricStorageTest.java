package io.rcagent.telemetry.metrics;

import io.rcagent.telemetry.storage.ClickHouseTransport;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricStorageTest {
    @Test void aggregationUsesTypedWindowParametersAndASeparateBucketAlias() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("{\"service\":\"orders\",\"instance\":\"one\",\"name\":\"latency\",\"kind\":\"GAUGE\",\"unit\":\"ms\",\"labelsJson\":\"{}\",\"observedMillis\":0,\"sampleValue\":2,\"sampleCount\":2}");
        var store=new ClickHouseMetrics(transport,new ObjectMapper());
        var query=new MetricQuery("orders","latency",MetricKind.GAUGE,null,Instant.ofEpochSecond(10),Instant.ofEpochSecond(130),MetricAggregation.AVG,60,100,"state","used");
        assertThat(store.query(query).getFirst().value()).isEqualTo(2);
        verify(transport).query(argThat(sql -> sql.contains("avg(value) AS sampleValue") && sql.contains("AS observedMillis")
                && sql.contains("labels[{labelKey0:String}]={labelValue0:String}") && sql.contains("toJSONString(labels) AS labelsJson")
                && sql.contains("timestampMillis>={start:Int64}") && sql.contains("timestampMillis<{end:Int64}")),
                argThat(params -> params.get("start").equals("10000") && params.get("end").equals("130000")
                        && params.get("bucketMillis").equals("60000") && params.get("labelKey0").equals("state") && params.get("labelValue0").equals("used")));
    }
    @Test void wholeMinuteIdempotentGaugeAggregatesUseRollupsWithHistoricalFallback() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("");
        var store=new ClickHouseMetrics(transport,new ObjectMapper());
        store.query(new MetricQuery("orders","latency",MetricKind.GAUGE,null,Instant.EPOCH,Instant.ofEpochSecond(120),MetricAggregation.MIN,60,100));
        verify(transport).query(argThat(sql -> sql.contains("minMerge(minimum)") && sql.contains("metrics_1m_epoch")
                && sql.contains("timestampMillis<cutoff") && sql.contains("minuteMillis>=cutoff") && sql.contains("uniqExactMerge(samples)")),anyMap());
        clearInvocations(transport);
        store.query(new MetricQuery("orders","requests",MetricKind.COUNTER,null,Instant.EPOCH,Instant.ofEpochSecond(120),MetricAggregation.LAST,60,100));
        verify(transport).query(argThat(sql -> sql.contains("metrics_1m") && sql.contains("argMaxMerge(latest)")),anyMap());
    }
    @Test void missingAggregateValueIsRejectedRatherThanCoercedToZero() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("{\"service\":\"orders\",\"instance\":\"one\",\"name\":\"latency\",\"kind\":\"GAUGE\",\"unit\":\"ms\",\"labelsJson\":\"{}\",\"observedMillis\":0,\"sampleValue\":null,\"sampleCount\":2}");
        var store=new ClickHouseMetrics(transport,new ObjectMapper());
        assertThatThrownBy(() -> store.query(new MetricQuery("orders","latency",MetricKind.GAUGE,null,Instant.EPOCH,Instant.ofEpochSecond(60),MetricAggregation.AVG,60,100)))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void batchUsesOneParameterizedUnionAndKeepsEachSelectionBounded() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("{\"selectionIndex\":1,\"service\":\"orders\",\"instance\":\"one\",\"name\":\"latency\",\"kind\":\"GAUGE\",\"unit\":\"ms\",\"labelsJson\":\"{}\",\"observedMillis\":0,\"sampleValue\":2,\"sampleCount\":1}");
        var query=new MetricQuery("orders","latency",MetricKind.GAUGE,"one",Instant.EPOCH,Instant.ofEpochSecond(60),MetricAggregation.RAW,1,100);
        var result=new ClickHouseMetrics(transport,new ObjectMapper()).queryBatch(List.of(query,query));
        assertThat(result.getFirst()).isEmpty(); assertThat(result.get(1).getFirst().value()).isEqualTo(2);
        verify(transport,times(1)).query(argThat(sql -> sql.contains("UNION ALL") && sql.contains("{q0_service:String}") && sql.contains("{q1_service:String}")
            && sql.contains("LIMIT {q0_limit:UInt32}") && sql.contains("LIMIT {q1_limit:UInt32}")),argThat(parameters -> parameters.get("q0_limit").equals("101") && parameters.get("q1_instance").equals("one")));
    }
    @Test void labelOrderDoesNotChangeStoredSeriesIdentity() throws Exception {
        var transport=mock(ClickHouseTransport.class);
        var labels=new LinkedHashMap<String,String>(); labels.put("z","2"); labels.put("a","1");
        var sample=new MetricSample(UUID.randomUUID(),Instant.EPOCH,"orders","one","latency",MetricKind.GAUGE,"ms",labels,0.0);
        new ClickHouseMetrics(transport,new ObjectMapper()).append(List.of(sample));
        @SuppressWarnings({"unchecked","rawtypes"}) org.mockito.ArgumentCaptor<List<String>> rows=org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(transport).insertRows(eq("metrics"),eq("eventId,timestampMillis,service,instance,name,kind,unit,labels,value"),rows.capture());
        assertThat(new ObjectMapper().readTree(rows.getValue().getFirst()).get("labels").toString()).isEqualTo("{\"a\":\"1\",\"z\":\"2\"}");
    }
}
