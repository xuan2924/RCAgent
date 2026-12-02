package io.rcagent.auth;

import org.springframework.security.core.userdetails.UserDetailsService;

/** 可插拔认证 SPI：核心安全链只依赖该接口，切换本地账号/OIDC 不改核心代码。 */
public interface AuthBackend {
    /** 角色名（不含 ROLE_ 前缀），按 VIEWER &lt; OPERATOR &lt; APPROVER &lt; ADMIN 层级授权。 */
    java.util.Set<String> ROLES = java.util.Set.of("VIEWER", "OPERATOR", "APPROVER", "ADMIN");

    UserDetailsService userDetailsService();
}
