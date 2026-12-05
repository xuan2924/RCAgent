package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.storage.ClickHouseTransport;
import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpanStorageTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void preservesNanosecondsAndUsesContentIdentityToRetainConflicts() throws Exception {
        var transport=mock(ClickHouseTransport.class);
        var json=new ObjectMapper();
        var store=new ClickHouseSpans(transport,json,validators.getValidator());
        var original=span(Instant.parse("2026-01-01T00:00:00.123456790Z"),Map.of("a","1","z","2"));
        var reordered=new LinkedHashMap<String,String>(); reordered.put("z","2"); reordered.put("a","1");
        store.append(List.of(original,span(original.end(),reordered),span(original.end().plusNanos(1),reordered)));
        @SuppressWarnings({"unchecked","rawtypes"}) org.mockito.ArgumentCaptor<List<String>> capture=org.mockito.ArgumentCaptor.forClass((Class) List.class);
        verify(transport).insertRows(eq("spans"),anyString(),capture.capture());
        var lines=capture.getValue();
        ObjectNode first=(ObjectNode) json.readTree(lines.get(0));
        assertThat(first.get("startNanos").asLong()).isEqualTo(1767225600123456789L);
        assertThat(first.get("contentHash").asText()).isEqualTo(json.readTree(lines.get(1)).get("contentHash").asText())
                .isNotEqualTo(json.readTree(lines.get(2)).get("contentHash").asText());
        first.remove("contentHash"); first.put("startNanos","1767225600123456789");
        when(transport.query(anyString(),anyMap())).thenReturn(json.writeValueAsString(first));
        var window=new TraceWindow(original.traceId(),original.start().minusSeconds(1),original.end().plusSeconds(1));
        assertThat(store.trace(window)).containsExactly(original);
        verify(transport).query(argThat(sql -> sql.contains("FROM spans FINAL") && sql.contains("startNanos<{end:Int64}")),
                argThat(params -> params.get("start").equals("1767225599123456789")));
        first.putNull("endNanos"); when(transport.query(anyString(),anyMap())).thenReturn(json.writeValueAsString(first));
        assertThatThrownBy(() -> store.trace(window)).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void bulkSelectionUsesABoundedTypedArrayAndHalfOpenWindow() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("");
        var store=new ClickHouseSpans(transport,new ObjectMapper(),validators.getValidator());
        String trace="00000000000000000000000000000001";
        assertThat(store.select(new SpanSelection(List.of(trace),Instant.EPOCH,Instant.ofEpochSecond(1),2000))).isEmpty();
        verify(transport).query(argThat(sql -> sql.contains("IN {traceIds:Array(String)}") && sql.contains("startNanos<{end:Int64}")),
                argThat(params -> params.get("traceIds").equals("['"+trace+"']") && params.get("end").equals("1000000000") && params.get("limit").equals("2001")));
        assertThatThrownBy(() -> store.select(new SpanSelection(java.util.Collections.nCopies(101,trace),Instant.EPOCH,Instant.ofEpochSecond(1),2000)))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    private TraceSpan span(Instant end,Map<String,String> attributes) {
        return new TraceSpan("00000000000000000000000000000001","0000000000000001",null,"orders","one","checkout",SpanKind.SERVER,
                Instant.parse("2026-01-01T00:00:00.123456789Z"),end,SpanStatus.OK,"",attributes);
    }
}
