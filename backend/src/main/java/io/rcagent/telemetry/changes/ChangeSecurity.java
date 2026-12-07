package io.rcagent.telemetry.changes;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BearerBodyBoundary;
import io.rcagent.common.BearerCredential;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** The same bearer credential and byte/concurrency boundary as telemetry ingestion, on a dedicated stateless chain. */
@Configuration
public class ChangeSecurity {
    @Bean
    @Order(3)
    SecurityFilterChain changeSecurityFilterChain(HttpSecurity http, BearerCredential ingestion, ObjectMapper json) throws Exception {
        return http.securityMatchers(matchers -> matchers.requestMatchers(
                        org.springframework.http.HttpMethod.POST, "/api/changes/webhook"))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.disable())
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(new BearerBodyBoundary(ingestion.token(), ingestion.previousToken(),
                        new BearerBodyBoundary.Budget(256 * 1024, 4, "INVALID_CHANGE_CREDENTIAL", "CHANGE_BUSY", "CHANGE_PAYLOAD_TOO_LARGE"), json),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }
}
