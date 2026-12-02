package io.rcagent.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** provider=local 使用 accounts；provider=oidc 目前仅为配置占位。凭据只经环境变量注入。 */
@ConfigurationProperties("rcagent.auth")
@Validated
public record AuthProperties(@NotBlank @Pattern(regexp = "local|oidc") String provider, @Valid List<Account> accounts) {
    public AuthProperties {
        provider = provider == null || provider.isBlank() ? "local" : provider;
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
    }

    public record Account(@NotBlank @Size(max = 100) String username,
            @NotBlank @Pattern(regexp = "\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}") String passwordHash,
            @NotBlank String role) {
        @Override public String toString() { return "Account[" + username + ", role=" + role + "]"; }
    }

    @Override public String toString() { return "AuthProperties[provider=" + provider + ", accounts=" + accounts.size() + "]"; }
}
