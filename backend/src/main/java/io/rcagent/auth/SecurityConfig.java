package io.rcagent.auth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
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
    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/api/session/csrf", "/api/session/login", "/error").permitAll()
                        .anyRequest().hasRole("ADMIN"))
                .csrf(c -> c.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
                .formLogin(f -> f.loginProcessingUrl("/api/session/login")
                        .successHandler((req,res,auth) -> res.setStatus(204))
                        .failureHandler((req,res,e) -> { res.setStatus(401); res.setContentType("application/json"); res.getWriter().write("{\"code\":\"INVALID_CREDENTIALS\",\"message\":\"用户名或密码错误\"}"); }))
                .logout(l -> l.logoutUrl("/api/session/logout").logoutSuccessHandler((req,res,a) -> res.setStatus(204)))
                .exceptionHandling(e -> e.authenticationEntryPoint((req,res,x) -> res.setStatus(401)))
                .requestCache(c -> c.disable()).build();
    }
}
