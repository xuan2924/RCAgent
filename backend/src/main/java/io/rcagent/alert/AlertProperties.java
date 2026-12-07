package io.rcagent.alert;

import jakarta.validation.constraints.*;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.alerts")
public record AlertProperties(
        String token,
        String previousToken,
        @NotBlank @Pattern(regexp = "[a-zA-Z0-9._:-]{1,64}") String source,
        @Min(0) @Max(86400) int cooldownSeconds,
        @Min(60) @Max(86400) int windowSeconds,
        @DefaultValue("16") @Min(1) @Max(1024) int maxConcurrentWebhooks) {
    @AssertTrue(
            message =
                    "Alert credentials must be empty (disabled) or valid 32–1000 character Bearer"
                        + " tokens")
    public boolean isCredentialConfigurationValid() {
        return valid(token)
                && valid(previousToken)
                && (previousToken == null
                        || previousToken.isEmpty()
                        || token != null && !token.isEmpty());
    }

    private static boolean valid(String value) {
        return value == null
                || value.isEmpty()
                || value.length() >= 32
                        && value.length() <= 1000
                        && value.matches("[A-Za-z0-9._~+/-]+=*");
    }

    @Override
    public String toString() {
        return "AlertProperties[token=REDACTED, previousToken=REDACTED, source="
                + source
                + ", cooldownSeconds="
                + cooldownSeconds
                + ", windowSeconds="
                + windowSeconds
                + ", maxConcurrentWebhooks="
                + maxConcurrentWebhooks
                + "]";
    }
}
