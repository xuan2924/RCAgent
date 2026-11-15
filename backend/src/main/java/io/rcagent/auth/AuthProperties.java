package io.rcagent.auth;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("rcagent.auth")
@Validated
public record AuthProperties(@NotBlank @Size(max=100) String username,
        @NotBlank @Pattern(regexp="\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}") String passwordHash) {
    @Override public String toString() { return "AuthProperties[redacted]"; }
}
