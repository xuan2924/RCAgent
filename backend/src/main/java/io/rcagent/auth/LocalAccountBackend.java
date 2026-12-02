package io.rcagent.auth;

import java.util.HashSet;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

/** 本地多角色账号实现；校验失败的错误信息不包含密码散列。 */
public final class LocalAccountBackend implements AuthBackend {
    private final UserDetailsService users;

    public LocalAccountBackend(AuthProperties properties) {
        if (properties.accounts().isEmpty()) throw new IllegalStateException("本地认证至少需要配置一个账号");
        var names = new HashSet<String>();
        var details = new java.util.ArrayList<UserDetails>();
        for (var account : properties.accounts()) {
            if (!ROLES.contains(account.role()))
                throw new IllegalStateException("账号 " + account.username() + " 的角色无效: " + account.role());
            if (!names.add(account.username()))
                throw new IllegalStateException("账号重复: " + account.username());
            details.add(User.withUsername(account.username()).password(account.passwordHash()).roles(account.role()).build());
        }
        users = new InMemoryUserDetailsManager(details);
    }

    @Override public UserDetailsService userDetailsService() { return users; }
}
