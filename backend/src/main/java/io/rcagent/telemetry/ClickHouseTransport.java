package io.rcagent.telemetry;

import java.util.Map;

public interface ClickHouseTransport {
    String execute(String statement, Map<String,String> parameters);
}
