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
    @Bean UserDetailsService users(AuthProperties config) {
        return new InMemoryUserDetailsManager(User.withUsername(config.username()).password(config.passwordHash()).roles("ADMIN").build());
    }
    @Bean SecurityFilterChain security(HttpSecurity http, ObjectMapper json) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/api/session/csrf", "/api/session/login", "/error").permitAll()
                        .anyRequest().hasRole("ADMIN"))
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
