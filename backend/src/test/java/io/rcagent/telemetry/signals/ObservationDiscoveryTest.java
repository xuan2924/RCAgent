package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import java.time.Instant;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ObservationDiscoveryTest {
    private final ClickHouseTransport transport = mock(ClickHouseTransport.class);
    private final ObservationDiscovery discovery = new ObservationDiscovery(transport, new ObjectMapper());
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");
    private final Instant end = start.plusSeconds(60);

    @Test void discoversServicesAcrossSignalsWithCorrectTimeUnits() {
        when(transport.query(anyString(), anyMap())).thenReturn("{\"service\":\"api\"}\n{\"service\":\"db\"}");
        var result = discovery.services(start, end);
        assertThat(result.services()).containsExactly("api", "db");
        assertThat(result.truncated()).isFalse();
        verify(transport).query(argThat(sql -> sql.contains("FROM observation_catalog_1h")
                && sql.contains("hourMillis>=intDiv({start:Int64},3600000)*3600000") && sql.contains("hourMillis<{end:Int64}")
                && sql.contains("SELECT DISTINCT service") && sql.contains("LIMIT 101")),
                eq(Map.of("start", Long.toString(start.toEpochMilli()), "end", Long.toString(end.toEpochMilli()))));
    }

    @Test void boundsCatalogAndLabelKeysIndependently() {
        String keys = IntStream.range(0, 33).mapToObj(i -> "\"key" + i + "\"").collect(java.util.stream.Collectors.joining(","));
        String rows = IntStream.range(0, 101).mapToObj(i -> "{\"name\":\"metric" + i
                + "\",\"kind\":\"COUNTER\",\"unit\":\"1\",\"labelKeys\":[" + keys + "]}\n")
                .collect(java.util.stream.Collectors.joining());
        when(transport.query(anyString(), anyMap())).thenReturn(rows);
        var result = discovery.metrics("api", start, end);
        assertThat(result.metrics()).hasSize(100);
        assertThat(result.truncated()).isTrue();
        assertThat(result.metrics().getFirst().kind()).isEqualTo(MetricKind.COUNTER);
        assertThat(result.metrics().getFirst().labelKeys()).hasSize(32);
        assertThat(result.metrics().getFirst().labelsTruncated()).isTrue();
        verify(transport).query(contains("arraySlice(arraySort(groupUniqArrayArray(labelKeySet)),1,33)"),
                argThat(parameters -> parameters.get("service").equals("api")));
    }

    @Test void truncatesServicesAndPreservesEmptyResults() {
        String rows = IntStream.range(0, 101).mapToObj(i -> "{\"service\":\"svc" + i + "\"}\n")
                .collect(java.util.stream.Collectors.joining());
        when(transport.query(anyString(), anyMap())).thenReturn(rows, "", "");
        assertThat(discovery.services(start, end).truncated()).isTrue();
        assertThat(discovery.services(start, end).services()).isEmpty();
        var empty = discovery.metrics("api", start, end);
        assertThat(empty.metrics()).isEmpty();
        assertThat(empty.truncated()).isFalse();
    }

    @Test void rejectsInvalidWindowsAndServiceBeforeQuerying() {
        for (Instant invalidEnd : new Instant[] {start, start.minusSeconds(1), start.plusSeconds(86401), end.plusNanos(1), null}) {
            assertThatThrownBy(() -> discovery.services(start, invalidEnd)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> discovery.metrics("api", start, invalidEnd)).isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> discovery.services(Instant.EPOCH.minusMillis(1), end)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> discovery.metrics("' OR 1=1", start, end)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(transport);
    }

    @Test void malformedStorageResponseIsNotEmptyData() {
        when(transport.query(anyString(), anyMap())).thenReturn("not json");
        assertThatThrownBy(() -> discovery.services(start, end)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> discovery.metrics("api", start, end)).isInstanceOf(BusinessException.class);
    }

    @Test void exposesStructuredHttpCatalogs() throws Exception {
        when(transport.query(anyString(), anyMap())).thenReturn("{\"service\":\"api\"}",
                "{\"name\":\"cpu\",\"kind\":\"GAUGE\",\"unit\":\"%\",\"labelKeys\":[]}");
        var aliases = org.mockito.Mockito.mock(io.rcagent.alias.ServiceAliasService.class);
        when(aliases.resolve("api", null)).thenReturn(new io.rcagent.alias.ServiceAliasService.Resolution("api", "api", null, false));
        var mvc = MockMvcBuilders.standaloneSetup(new ObservationDiscoveryController(discovery, aliases, new ReadBulkheads())).build();
        mvc.perform(get("/api/telemetry/services").param("start", start.toString()).param("end", end.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.services[0]").value("api"));
        mvc.perform(get("/api/telemetry/metrics").param("service", "api").param("start", start.toString()).param("end", end.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.metrics[0].name").value("cpu"))
                .andExpect(jsonPath("$.metrics[0].labelsTruncated").value(false));
    }
}
