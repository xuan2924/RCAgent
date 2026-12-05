package io.rcagent.telemetry.storage;

import java.util.List;
import java.util.Map;

public interface ClickHouseTransport {
    String query(String statement, Map<String,String> parameters);
    /** Streams JSONEachRow lines into table through the client-v2 compressed insert; returns only after ClickHouse acknowledges, otherwise throws. */
    void insertRows(String table, String columns, List<String> jsonRows);
}
