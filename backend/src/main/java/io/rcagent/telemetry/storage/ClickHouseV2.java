package io.rcagent.telemetry.storage;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** The only ClickHouse transport: client-v2 streaming, LZ4-compressed micro-batch writes and typed {name:Type} reads. */
@Component
public class ClickHouseV2 implements ClickHouseTransport {
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;
    private final Client client;
    private final StorageAdmission admission;

    @org.springframework.beans.factory.annotation.Autowired
    public ClickHouseV2(TelemetryProperties config, StorageAdmission admission) {
        this(new Client.Builder().addEndpoint(config.clickhouseUrl().toString()).setUsername(config.username())
                .setPassword(config.password()).setOption("database", "rcagent").compressClientRequest(true).useHttpCompression(true)
                .setConnectTimeout(2, java.time.temporal.ChronoUnit.SECONDS).setSocketTimeout(8, java.time.temporal.ChronoUnit.SECONDS)
                .setMaxConnections(8).build(), admission);
    }
    ClickHouseV2(Client client, StorageAdmission admission) { this.client = client; this.admission = admission; }

    @Override public String query(String statement, Map<String,String> parameters) {
        // client-v2 answers a format-less statement in a binary default with a header line; never let that pass as data.
        if (!statement.matches("(?is).*\\bFORMAT\\s+\\w+\\s*;?\\s*$")) throw new IllegalArgumentException("ClickHouse query must end with an explicit FORMAT clause");
        var settings = new QuerySettings().serverSetting("max_execution_time", "5").serverSetting("max_result_bytes", "4194304")
                .serverSetting("result_overflow_mode", "throw");
        try (var permit = admission.acquire(StorageAdmission.Access.READ);
             var response = client.query(statement, Map.<String,Object>copyOf(parameters), settings).get(8, TimeUnit.SECONDS)) {
            byte[] body = response.getInputStream().readNBytes(MAX_RESPONSE_BYTES + 1);
            if (body.length > MAX_RESPONSE_BYTES) throw unavailable();
            return new String(body, StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception e) {
            if (e instanceof BusinessException business) throw business;
            throw unavailable();
        }
    }

    @Override public void insertRows(String table, String columns, List<String> jsonRows) {
        if (jsonRows.isEmpty()) return;
        byte[] payload = (String.join("\n", jsonRows) + "\n").getBytes(StandardCharsets.UTF_8);
        var settings = new InsertSettings().compressClientRequest(true).useHttpCompression(true);
        try (var permit = admission.acquire(StorageAdmission.Access.WRITE);
             var ignored = client.insert(table, List.of(columns.split(",")), new ByteArrayInputStream(payload), ClickHouseFormat.JSONEachRow, settings)
                     .get(8, TimeUnit.SECONDS)) {
            // Closing the response means ClickHouse acknowledged the insert; any failure surfaces as an exception below.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw writeFailed();
        } catch (Exception e) {
            if (e instanceof BusinessException business) throw business;
            throw writeFailed();
        }
    }

    /** Runs one administrative statement (DDL, SYSTEM, ALTER) through client-v2; throws unless ClickHouse acknowledges it. */
    public void execute(String statement) {
        try (var permit = admission.acquire(StorageAdmission.Access.WRITE);
             var ignored = client.execute(statement).get(30, TimeUnit.SECONDS)) {
            // Acknowledged.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw writeFailed();
        } catch (Exception e) {
            if (e instanceof BusinessException business) throw business;
            throw writeFailed();
        }
    }

    public boolean ping() { return client.ping(2000); }
    @jakarta.annotation.PreDestroy public void close() { client.close(); }
    private static BusinessException unavailable() { return new BusinessException("TELEMETRY_UNAVAILABLE", "诊断数据存储不可用，请稍后重试", HttpStatus.SERVICE_UNAVAILABLE); }
    private static BusinessException writeFailed() { return new BusinessException("TELEMETRY_WRITE_FAILED", "入库未确认，保留消息重试", HttpStatus.SERVICE_UNAVAILABLE); }
}
