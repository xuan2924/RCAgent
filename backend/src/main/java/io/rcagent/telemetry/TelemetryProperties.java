package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import java.net.URI;

@ConfigurationProperties("rcagent.telemetry")
@Validated
public record TelemetryProperties(@NotNull URI clickhouseUrl, @NotBlank String username, String password, @NotBlank String logTopic,@NotBlank String metricTopic,@NotBlank String spanTopic) {
    @AssertTrue public boolean isSafeEndpoint() {
        return clickhouseUrl!=null && java.util.Set.of("http","https").contains(clickhouseUrl.getScheme())
                && clickhouseUrl.getHost()!=null && clickhouseUrl.getUserInfo()==null && clickhouseUrl.getQuery()==null && clickhouseUrl.getFragment()==null;
    }
    @AssertTrue public boolean isPasswordConfigured() { return password!=null && !password.isBlank(); }
    @Override public String toString() { return "TelemetryProperties[redacted]"; }
}
