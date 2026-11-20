package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.ApiErrors;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.web.filter.OncePerRequestFilter;

/** HTTP ingress request budget only; this does not limit OTLP or Kafka throughput. */
public final class RedisIngestionLimits extends OncePerRequestFilter {
    private static final Set<String> SIGNALS = Set.of("logs", "metrics", "spans");
    // Zero admits the request; a positive result is the deficit-based retry delay in seconds.
    static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>("""
        -- Diagnostic callers supply a short-lived receipt key: concurrent DB misses spend one token.
        if KEYS[2] and redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
        local capacity = tonumber(ARGV[1])
        local refillPerSecond = tonumber(ARGV[2])
        local time = redis.call('TIME')
        local serverNowMs = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
        local state = redis.call('HMGET', KEYS[1], 'tokens', 'last')
        local tokens = tonumber(state[1]) or capacity
        local lastRefillMs = tonumber(state[2]) or serverNowMs
        local effectiveNow = math.max(serverNowMs, lastRefillMs)
        tokens = math.min(capacity, tokens + (effectiveNow - lastRefillMs) * refillPerSecond / 1000)
        local retryAfter = 0
        if tokens >= 1 then
            tokens = tokens - 1
        else
            retryAfter = math.max(1, math.ceil((1 - tokens) / refillPerSecond))
        end
        redis.call('HSET', KEYS[1], 'tokens', tokens, 'last', effectiveNow)
        local ttl = math.ceil(capacity / refillPerSecond * 1000) + 10000
        redis.call('PEXPIRE', KEYS[1], ttl)
        if KEYS[2] and retryAfter == 0 then redis.call('SET', KEYS[2], '1', 'PX', ttl) end
        return retryAfter
        """, Long.class);
    private final StringRedisTemplate redis;
    private final IngestionLimitProperties limits;
    private final ObjectMapper json;

    public RedisIngestionLimits(StringRedisTemplate redis, IngestionLimitProperties limits, ObjectMapper json) {
        this.redis = redis;
        this.limits = limits;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String signal = path.substring(path.lastIndexOf('/') + 1);
        if (!"POST".equals(request.getMethod()) || !SIGNALS.contains(signal)) {
            chain.doFilter(request, response);
            return;
        }
        Long retryAfter;
        try {
            retryAfter = redis.execute(ADMIT, List.of("rcagent:ingestion:tb:" + signal),
                    Long.toString(limits.capacity()), Double.toString(limits.refillPerSecond()));
            if (retryAfter == null || retryAfter < 0) {
                throw new IllegalStateException("Invalid admission result");
            }
        } catch (RuntimeException unavailable) {
            reject(response, 503, "INGESTION_COORDINATION_UNAVAILABLE", "采集协调暂不可用，请退避重试");
            return;
        }
        if (retryAfter > 0) {
            response.setHeader("Retry-After", Long.toString(retryAfter));
            reject(response, 429, "INGESTION_RATE_LIMITED", "采集请求超过请求预算，请退避重试");
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), new ApiErrors.ErrorBody(code, message));
    }
}
