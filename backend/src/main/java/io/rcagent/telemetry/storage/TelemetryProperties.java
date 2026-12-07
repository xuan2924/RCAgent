package io.rcagent.telemetry.storage;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;
import java.net.URI;

@ConfigurationProperties("rcagent.telemetry")
@Validated
public record TelemetryProperties(@NotNull URI clickhouseUrl, @NotBlank String username, String password,
        @DefaultValue("CLICKHOUSE") @NotNull MetricsBackend metricsBackend) {
    public enum MetricsBackend { CLICKHOUSE, PROMETHEUS, FEDERATED }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public TelemetryProperties {}

    public TelemetryProperties(URI clickhouseUrl, String username, String password) {
        this(clickhouseUrl, username, password, MetricsBackend.CLICKHOUSE);
    }

    @AssertTrue public boolean isSafeEndpoint() {
        return clickhouseUrl!=null && java.util.Set.of("http","https").contains(clickhouseUrl.getScheme())
                && clickhouseUrl.getHost()!=null && clickhouseUrl.getUserInfo()==null && clickhouseUrl.getQuery()==null && clickhouseUrl.getFragment()==null;
    }
    @AssertTrue public boolean isPasswordConfigured() { return password!=null && !password.isBlank(); }
    @Override public String toString() { return "TelemetryProperties[redacted]"; }
}
