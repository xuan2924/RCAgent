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
 * Windows are aligned to the hourly catalog before querying and caching, so nearby requests share a cache entry,
 * and prefix/cursor pagination removes the hard 100-item stop.
 */
@Service
public class ObservationDiscovery {
    private static final int DEFAULT_LIMIT = 100, MAX_LIMIT = 1000;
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
    public ObservationDiscovery(ClickHouseTransport transport, ObjectMapper json) {
        this.transport = transport;
        this.json = json;
    }
    private String query(String sql,Map<String,String> parameters) {
        if(cache==null) return transport.query(sql,parameters);
        return cache.read("discovery:"+sql+new java.util.TreeMap<>(parameters),() -> transport.query(sql,parameters));
    }

    public record ServicesResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> services,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nextCursor) {
        public ServicesResult(List<String> services, boolean truncated, Instant start, Instant end) {
            this(services, truncated, start, end, null);
        }
    }
    public record MetricDescriptor(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MetricKind kind,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String unit,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> labelKeys,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean labelsTruncated) {}
    public record MetricsResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MetricDescriptor> metrics,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nextCursor) {
        public MetricsResult(List<MetricDescriptor> metrics, boolean truncated, Instant start, Instant end) {
            this(metrics, truncated, start, end, null);
        }
    }
    private record ServiceRow(String service) {}
    private record MetricRow(String name, MetricKind kind, String unit, List<String> labelKeys) {}

    public ServicesResult services(Instant start, Instant end) {
        return services(start, end, null, null, DEFAULT_LIMIT);
    }

    public ServicesResult services(Instant start, Instant end, String prefix, String cursor, int limit) {
        validateWindow(start, end);
        validatePage(prefix, cursor, limit);
        var aligned = aligned(start, end);
        var parameters = new java.util.LinkedHashMap<String, String>();
        parameters.put("start", Long.toString(aligned.start().toEpochMilli()));
        parameters.put("end", Long.toString(aligned.end().toEpochMilli()));
        parameters.put("prefix", blankToEmpty(prefix));
        parameters.put("cursor", blankToEmpty(cursor));
        parameters.put("limit", Integer.toString(limit + 1));
        String sql = "SELECT DISTINCT service FROM observation_catalog_1h" + HOURS
                + " AND ({prefix:String}='' OR startsWith(service,{prefix:String}))"
                + " AND ({cursor:String}='' OR service>{cursor:String})"
                + " ORDER BY service LIMIT {limit:UInt32} FORMAT JSONEachRow";
        var rows = decode(query(sql, parameters), ServiceRow.class);
        if (rows.stream().anyMatch(row -> row.service() == null)) throw invalidResponse();
        var services = rows.stream().limit(limit).map(ServiceRow::service).toList();
        boolean truncated = rows.size() > limit;
        return new ServicesResult(services, truncated, start, end, truncated ? services.getLast() : null);
    }

    public MetricsResult metrics(String service, Instant start, Instant end) {
        return metrics(service, start, end, null, null, DEFAULT_LIMIT);
    }

    public MetricsResult metrics(String service, Instant start, Instant end, String prefix, String cursor, int limit) {
        validateWindow(start, end);
        validatePage(prefix, cursor, limit);
        if (service == null || !service.matches("[a-zA-Z0-9._:-]{1,128}")) {
            throw new BusinessException("INVALID_QUERY", "服务名称无效", HttpStatus.BAD_REQUEST);
        }
        var aligned = aligned(start, end);
        // Aggregate keys only: never group by or return high-cardinality label values.
        String sql = "SELECT name,kind,unit,arraySlice(arraySort(groupUniqArrayArray(labelKeySet)),1,33) AS labelKeys "
                + "FROM observation_catalog_1h" + HOURS + " AND signal='metrics' AND service={service:String} "
                + "AND ({prefix:String}='' OR startsWith(name,{prefix:String})) "
                + "AND ({cursor:String}='' OR concat(name,'#',kind,'#',unit)>{cursor:String}) "
                + "GROUP BY name,kind,unit ORDER BY name,kind,unit LIMIT {limit:UInt32} FORMAT JSONEachRow";
        var parameters = new java.util.LinkedHashMap<String, String>();
        parameters.put("start", Long.toString(aligned.start().toEpochMilli()));
        parameters.put("end", Long.toString(aligned.end().toEpochMilli()));
        parameters.put("service", service);
        parameters.put("prefix", blankToEmpty(prefix));
        parameters.put("cursor", blankToEmpty(cursor));
        parameters.put("limit", Integer.toString(limit + 1));
        var rows = decode(query(sql, parameters), MetricRow.class);
        if (rows.stream().anyMatch(row -> row.name() == null || row.kind() == null
                || row.unit() == null || row.labelKeys() == null)) {
            throw invalidResponse();
        }
        var metrics = rows.stream().limit(limit)
                .map(row -> new MetricDescriptor(row.name(), row.kind(), row.unit(),
                        row.labelKeys().stream().limit(LABEL_LIMIT).toList(), row.labelKeys().size() > LABEL_LIMIT))
                .toList();
        boolean truncated = rows.size() > limit;
        String next = truncated ? cursorKey(rows.get(limit - 1)) : null;
        return new MetricsResult(metrics, truncated, start, end, next);
    }

    private static String cursorKey(MetricRow row) { return row.name() + "#" + row.kind() + "#" + row.unit(); }

    private static String blankToEmpty(String value) { return value == null || value.isBlank() ? "" : value.strip(); }

    private static void validatePage(String prefix, String cursor, int limit) {
        if (limit < 1 || limit > MAX_LIMIT || prefix != null && !prefix.isBlank() && !prefix.matches("[a-zA-Z0-9._:-]{1,128}")
                || cursor != null && !cursor.isBlank() && cursor.length() > 512) {
            throw new BusinessException("INVALID_QUERY", "前缀/游标非法或每页条数须为 1–1000", HttpStatus.BAD_REQUEST);
        }
    }

    private static Window aligned(Instant start, Instant end) {
        long alignedStart = Math.floorDiv(start.toEpochMilli(), 3600000L) * 3600000L;
        // Ceil the end so a window ending inside an hour still includes that hour's catalog bucket.
        long alignedEnd = Math.floorDiv(end.toEpochMilli() + 3599999L, 3600000L) * 3600000L;
        return new Window(Instant.ofEpochMilli(alignedStart), Instant.ofEpochMilli(alignedEnd));
    }
    private record Window(Instant start, Instant end) {}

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
