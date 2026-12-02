package io.rcagent.mock;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@Configuration
public class MockSecurity {
    @Bean SecurityFilterChain mockSecurityFilterChain(HttpSecurity http,MockProperties config) throws Exception {
        http.csrf(csrf -> csrf.disable()).sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable()).formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
                .authorizeHttpRequests(auth -> auth.requestMatchers("/api/mock/**").hasRole("MOCK_CONTROL").anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.opaqueToken(opaque -> opaque.introspector(token -> {
                    if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),config.controlToken().getBytes(StandardCharsets.UTF_8)))
                        throw new BadOpaqueTokenException("Invalid mock control credential");
                    return new DefaultOAuth2AuthenticatedPrincipal("mock-control",Map.of("sub","mock-control"),AuthorityUtils.createAuthorityList("ROLE_MOCK_CONTROL"));
                })))
                .addFilterAfter(new ControlBodyLimit(),AuthorizationFilter.class);
        return http.build();
    }
    /** Only small fixed-length control commands are supported; no unbounded chunked JSON decoding. */
    private static final class ControlBodyLimit extends OncePerRequestFilter {
        @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
            if ("POST".equals(request.getMethod())) {
                long length=request.getContentLengthLong();
                // Published reports can be larger than fixed control commands; stay bounded.
                long limit=request.getRequestURI().startsWith("/api/mock/events") ? 262144 : 4096;
                if (length<0 || length>limit) {
                    response.setStatus(length<0?411:413); response.setContentType("application/json");
                    response.getWriter().write("{\"code\":\"CONTROL_BODY_LIMIT\",\"message\":\"A fixed Content-Length of at most 4096 bytes is required\"}");
                    return;
                }
            }
            chain.doFilter(request,response);
        }
    }
}
