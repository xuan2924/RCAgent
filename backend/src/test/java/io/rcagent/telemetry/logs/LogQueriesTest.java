package io.rcagent.telemetry.logs;

import io.rcagent.telemetry.storage.ClickHouseTransport;
import org.junit.jupiter.api.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LogQueriesTest {
    private final jakarta.validation.ValidatorFactory factory=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { factory.close(); }
    @Test void suppliedInvalidTraceIdsAreErrorsNotEmptyResults() {
        var transport = mock(ClickHouseTransport.class);
        when(transport.query(anyString(), anyMap())).thenReturn("");
        var queries = new LogQueries(new ClickHouseLogs(transport, new ObjectMapper()), factory.getValidator());
        for (String id : List.of("00000000000000000000000000000000", "", "ABCDEF0123456789ABCDEF0123456789AB", "abc", "g123456789abcdef0123456789abcdef")) {
            assertThatThrownBy(() -> queries.query(new LogQuery("orders", null, Instant.EPOCH,
                    Instant.EPOCH.plusSeconds(60), null, id, 20, 0)))
                    .isInstanceOf(io.rcagent.common.BusinessException.class);
        }
    }
    @Test void canonicalTraceIdAndOmittedFilterContinueToQuery() {
        var transport = mock(ClickHouseTransport.class);
        when(transport.query(anyString(), anyMap())).thenReturn("");
        var queries = new LogQueries(new ClickHouseLogs(transport, new ObjectMapper()), factory.getValidator());
        for (String id : Arrays.asList(null, "0123456789abcdef0123456789abcdef"))
            assertThat(queries.query(new LogQuery("orders", null, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), null, id, 20, 0)).state()).isEqualTo("NO_DATA");
    }
    @Test void bindsKeywordRatherThanInterpolatingAndPreservesZeroTimestamp() {
        var transport=mock(ClickHouseTransport.class);
        when(transport.query(anyString(),anyMap())).thenReturn("{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"timestampMillis\":0,\"service\":\"orders\",\"instance\":\"one\",\"severity\":\"INFO\",\"bodyJson\":\"\\\"ok\\\"\",\"attributesJson\":\"{}\",\"protocolJson\":\"{}\",\"traceId\":null,\"spanId\":null}\n");
        var store=new ClickHouseLogs(transport,new ObjectMapper());
        String keyword="' OR 1=1 --";
        var query=new LogQuery("orders",null,Instant.EPOCH,Instant.EPOCH.plusSeconds(60),keyword,null,20,0);
        var page=new LogQueries(store,factory.getValidator()).query(query);
        assertThat(page.rows().getFirst().timestamp()).isEqualTo(Instant.EPOCH);
        verify(transport).query(argThat(sql -> !sql.contains(keyword) && sql.contains("{keyword:String}") && sql.contains("bodyLower LIKE {keywordPattern:String}")),
                argThat(params -> params.get("keyword").equals(keyword) && params.get("keywordPattern").equals("%"+keyword.toLowerCase()+"%")));
    }
    @Test void anErrorBodyCannotBeTreatedAsASuccessfulInsert() {
        var transport=mock(ClickHouseTransport.class);
        org.mockito.Mockito.doThrow(new io.rcagent.common.BusinessException("TELEMETRY_WRITE_FAILED","unacknowledged",org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE))
                .when(transport).insertRows(anyString(),anyString(),org.mockito.ArgumentMatchers.anyList());
        var store=new ClickHouseLogs(transport,new ObjectMapper());
        var entry=new LogEntry(UUID.randomUUID(),Instant.EPOCH,"orders","one","INFO","ok",null,null);
        assertThatThrownBy(() -> store.append(List.of(entry))).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void emptyDataIsDistinctFromQueryFailureAndInvalidWindow() {
        var transport=mock(ClickHouseTransport.class);
        var queries=new LogQueries(new ClickHouseLogs(transport,new ObjectMapper()),factory.getValidator());
        var query=new LogQuery("orders",null,Instant.EPOCH,Instant.EPOCH.plusSeconds(60),null,null,20,0);
        when(transport.query(anyString(),anyMap())).thenReturn("");
        assertThat(queries.query(query).state()).isEqualTo("NO_DATA");
        when(transport.query(anyString(),anyMap())).thenReturn("Code: database error");
        assertThatThrownBy(() -> queries.query(query)).isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThatThrownBy(() -> queries.query(new LogQuery("orders",null,Instant.EPOCH,Instant.EPOCH,null,null,20,0)))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
}
