package io.rcagent.auth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.ApiErrors.ErrorBody;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean static org.springframework.security.access.hierarchicalroles.RoleHierarchy roleHierarchy() {
        return org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl.fromHierarchy(
                "ROLE_ADMIN > ROLE_APPROVER\nROLE_APPROVER > ROLE_OPERATOR\nROLE_OPERATOR > ROLE_VIEWER");
    }
    @Bean AuthBackend authBackend(AuthProperties config) {
        return "oidc".equals(config.provider()) ? new OidcAuthBackend() : new LocalAccountBackend(config);
    }
    @Bean UserDetailsService users(AuthBackend backend) { return backend.userDetailsService(); }
    @Bean SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/api/session/csrf", "/api/session/login", "/error").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/api/telemetry/kafka-health").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST,
                                "/api/tasks/*/remediation-requests/*/decision",
                                "/api/tasks/*/remediation-requests/*/dispatch").hasRole("APPROVER")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/tasks/*/remediation-requests").hasRole("OPERATOR")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/configuration/**", "/api/knowledge/embedding").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/knowledge/embedding/**").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/service-aliases", "/api/domains").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/service-aliases", "/api/domains/*").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.DELETE, "/api/service-aliases", "/api/domains/*").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/**").hasRole("VIEWER")
                        .requestMatchers(org.springframework.http.HttpMethod.HEAD, "/api/**").hasRole("VIEWER")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/**").hasRole("OPERATOR")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/**").hasRole("OPERATOR")
                        .requestMatchers(org.springframework.http.HttpMethod.DELETE, "/api/**").hasRole("OPERATOR")
                        .anyRequest().denyAll())
                .csrf(c -> c.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
                .formLogin(f -> f.loginProcessingUrl("/api/session/login")
                        .successHandler((req,res,auth) -> res.setStatus(204))
                        .failureHandler((req,res,e) -> error(json, res, 401, "INVALID_CREDENTIALS", "用户名或密码错误")))
                .logout(l -> l.logoutUrl("/api/session/logout").logoutSuccessHandler((req,res,a) -> res.setStatus(204)))
                .exceptionHandling(e -> e.authenticationEntryPoint((req,res,x) -> error(json, res, 401, "UNAUTHENTICATED", "请先登录或重新登录"))
                        .accessDeniedHandler((req,res,x) -> error(json, res, 403, "FORBIDDEN", "权限不足或安全令牌失效，请刷新后重试")))
                .requestCache(c -> c.disable()).build();
    }
    private static void error(ObjectMapper json, HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), new ErrorBody(code, message));
    }
}
