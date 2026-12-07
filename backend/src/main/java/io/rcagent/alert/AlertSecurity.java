package io.rcagent.alert;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BearerBodyBoundary;
import io.rcagent.telemetry.ingest.IngestionProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableConfigurationProperties({AlertProperties.class, IngestionProperties.class})
public class AlertSecurity {
    @Bean
    @Order(2)
    SecurityFilterChain alertSecurityFilterChain(
            HttpSecurity http,
            AlertProperties config,
            IngestionProperties ingestion,
            ObjectMapper json)
            throws Exception {
        for (String credential : new String[] {config.token(), config.previousToken()}) {
            if (BearerBodyBoundary.matches(credential, ingestion.token())
                    || BearerBodyBoundary.matches(credential, ingestion.previousToken()))
                throw new IllegalStateException("Alert and ingestion credentials must be distinct");
        }
        return http.securityMatchers(
                        matchers ->
                                matchers.requestMatchers(
                                        org.springframework.http.HttpMethod.POST,
                                        "/api/alerts/webhook",
                                        "/api/alerts/webhook/*"))
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.disable())
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(
                        new BearerBodyBoundary(
                                config.token(),
                                config.previousToken(),
                                new BearerBodyBoundary.Budget(
                                        256 * 1024,
                                        config.maxConcurrentWebhooks(),
                                        "INVALID_ALERT_CREDENTIAL",
                                        "ALERT_BUSY",
                                        "ALERT_BATCH_TOO_LARGE"),
                                json),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }
}
