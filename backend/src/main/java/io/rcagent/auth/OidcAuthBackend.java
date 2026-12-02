package io.rcagent.auth;

import org.springframework.security.core.userdetails.UserDetailsService;

/** OIDC/SSO 占位：仅保留 SPI 与 rcagent.auth.provider=oidc 配置入口，尚未实现令牌校验，启用时明确失败而非伪装可用。 */
public final class OidcAuthBackend implements AuthBackend {
    @Override public UserDetailsService userDetailsService() {
        throw new IllegalStateException("OIDC 认证尚未实现，请使用 rcagent.auth.provider=local");
    }
}
