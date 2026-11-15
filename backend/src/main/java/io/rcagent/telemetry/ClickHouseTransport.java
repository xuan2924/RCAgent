package io.rcagent.telemetry;

import java.util.Map;

public interface ClickHouseTransport {
    String query(String statement, Map<String,String> parameters);
    String insert(String statement);
}
