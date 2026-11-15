package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableConfigurationProperties(IngestionProperties.class)
public class IngestionSecurity {
    @Bean @Order(1)
    SecurityFilterChain ingestionSecurity(HttpSecurity http, IngestionProperties config, ObjectMapper json) throws Exception {
        return http.securityMatcher("/api/ingest/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(s -> s.disable()).requestCache(s -> s.disable()).csrf(s -> s.disable())
                .formLogin(s -> s.disable()).httpBasic(s -> s.disable()).logout(s -> s.disable())
                .addFilterBefore(new IngestionBoundary(config,json), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }
}
