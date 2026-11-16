package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BearerBodyBoundary;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableConfigurationProperties({IngestionProperties.class, IngestionLimitProperties.class})
public class IngestionSecurity {
    @Bean @Order(1)
    SecurityFilterChain ingestionSecurityFilterChain(HttpSecurity http, IngestionProperties config, ObjectMapper json,
            org.springframework.data.redis.core.StringRedisTemplate redis, IngestionLimitProperties limits) throws Exception {
        return http.securityMatcher("/api/ingest/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(s -> s.disable()).requestCache(s -> s.disable()).csrf(s -> s.disable())
                .formLogin(s -> s.disable()).httpBasic(s -> s.disable()).logout(s -> s.disable())
                .addFilterBefore(new BearerBodyBoundary(config.token(),config.previousToken(),
                        new BearerBodyBoundary.Budget(512*1024,4,"INVALID_INGESTION_CREDENTIAL","INGESTION_BUSY","BATCH_TOO_LARGE"),json),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new RedisIngestionLimits(redis,limits,json),BearerBodyBoundary.class)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }
}
