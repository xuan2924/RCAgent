package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.telemetry.read.VolatileReadCache;
import io.rcagent.telemetry.storage.ClickHouseTransport;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Bounded catalogs of observed data, not an inventory or a list of complete series identities.
 * Read from the hourly catalog: anything observed in an hour overlapping the window is listed.
 */
@Service
public class ObservationDiscovery {
    private static final int LIMIT = 100;
    private static final int LABEL_LIMIT = 32;
    private static final String HOURS =
            " WHERE hourMillis>=intDiv({start:Int64},3600000)*3600000 AND hourMillis<{end:Int64}";
    private final ClickHouseTransport transport;
    private final ObjectMapper json;
    private VolatileReadCache cache;

    @org.springframework.beans.factory.annotation.Autowired
    public ObservationDiscovery(ClickHouseTransport transport,ObjectMapper json,VolatileReadCache cache) {
        this(transport,json);
        this.cache=cache;
    }
    private String query(String sql,Map<String,String> parameters) {
        if(cache==null) return transport.query(sql,parameters);
        return cache.read("discovery:"+sql+new java.util.TreeMap<>(parameters),() -> transport.query(sql,parameters));
    }

    public record ServicesResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> services,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end) {}
    public record MetricDescriptor(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MetricKind kind,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String unit,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> labelKeys,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean labelsTruncated) {}
    public record MetricsResult(List<MetricDescriptor> metrics, boolean truncated, Instant start, Instant end) {}
    private record ServiceRow(String service) {}
    private record MetricRow(String name, MetricKind kind, String unit, List<String> labelKeys) {}

    public ObservationDiscovery(ClickHouseTransport transport, ObjectMapper json) {
        this.transport = transport;
        this.json = json;
    }

    public ServicesResult services(Instant start, Instant end) {
        validateWindow(start, end);
        String sql = "SELECT DISTINCT service FROM observation_catalog_1h" + HOURS
                + " ORDER BY service LIMIT 101 FORMAT JSONEachRow";
        var rows = decode(query(sql, parameters(start, end)), ServiceRow.class);
        if (rows.stream().anyMatch(row -> row.service() == null)) {
            throw invalidResponse();
        }
        return new ServicesResult(rows.stream().limit(LIMIT).map(ServiceRow::service).toList(),
                rows.size() > LIMIT, start, end);
    }

    public MetricsResult metrics(String service, Instant start, Instant end) {
        validateWindow(start, end);
        if (service == null || !service.matches("[a-zA-Z0-9._:-]{1,128}")) {
            throw new BusinessException("INVALID_QUERY", "服务名称无效", HttpStatus.BAD_REQUEST);
        }
        // Aggregate keys only: never group by or return high-cardinality label values.
        // The bounded aggregate retains one extra key to distinguish truncation from completeness.
        String sql = "SELECT name,kind,unit,arraySlice(arraySort(groupUniqArrayArray(labelKeySet)),1,33) AS labelKeys "
                + "FROM observation_catalog_1h" + HOURS + " AND signal='metrics' AND service={service:String} "
                + "GROUP BY name,kind,unit ORDER BY name,kind,unit LIMIT 101 FORMAT JSONEachRow";
        var parameters = new java.util.HashMap<>(parameters(start, end));
        parameters.put("service", service);
        var rows = decode(query(sql, parameters), MetricRow.class);
        if (rows.stream().anyMatch(row -> row.name() == null || row.kind() == null
                || row.unit() == null || row.labelKeys() == null)) {
            throw invalidResponse();
        }
        var metrics = rows.stream().limit(LIMIT)
                .map(row -> new MetricDescriptor(row.name(), row.kind(), row.unit(),
                        row.labelKeys().stream().limit(LABEL_LIMIT).toList(), row.labelKeys().size() > LABEL_LIMIT))
                .toList();
        return new MetricsResult(metrics, rows.size() > LIMIT, start, end);
    }

    private static Map<String, String> parameters(Instant start, Instant end) {
        return Map.of("start", Long.toString(start.toEpochMilli()), "end", Long.toString(end.toEpochMilli()));
    }

    private static void validateWindow(Instant start, Instant end) {
        if (start == null || end == null || !TelemetryTime.supported(start) || !TelemetryTime.supportedEnd(end)
                || start.getNano() % 1000000 != 0 || end.getNano() % 1000000 != 0 || !start.isBefore(end)
                || Duration.between(start, end).compareTo(Duration.ofHours(24)) > 0) {
            throw new BusinessException("INVALID_QUERY", "目录查询须为毫秒精度、递增且最长 24 小时", HttpStatus.BAD_REQUEST);
        }
    }

    private <T> List<T> decode(String response, Class<T> type) {
        try (var reader = json.readerFor(type).<T>readValues(response)) {
            return reader.readAll();
        } catch (IOException invalid) {
            throw invalidResponse();
        }
    }

    private static BusinessException invalidResponse() {
        return new BusinessException("DISCOVERY_DATA_INVALID", "观测目录查询结果无效，不视为空数据", HttpStatus.BAD_GATEWAY);
    }
}
