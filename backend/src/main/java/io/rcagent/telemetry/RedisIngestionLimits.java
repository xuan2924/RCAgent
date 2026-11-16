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

/** Runs inside the authenticated, bounded-body boundary; there are only three shared keys. */
public final class RedisIngestionLimits extends OncePerRequestFilter {
    private static final Set<String> SIGNALS = Set.of("logs", "metrics", "spans");
    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>("""
        local count = tonumber(redis.call('GET', KEYS[1]) or '0')
        if count >= tonumber(ARGV[1]) then return 0 end
        count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[2]) end
        return 1
        """, Long.class);
    private final StringRedisTemplate redis;
    private final IngestionLimitProperties limits;
    private final ObjectMapper json;
    public RedisIngestionLimits(StringRedisTemplate redis, IngestionLimitProperties limits, ObjectMapper json) {
        this.redis=redis; this.limits=limits; this.json=json;
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path=request.getRequestURI().substring(request.getContextPath().length());
        String signal=path.substring(path.lastIndexOf('/')+1);
        if (!"POST".equals(request.getMethod()) || !SIGNALS.contains(signal)) { chain.doFilter(request,response); return; }
        Long admitted;
        try {
            admitted=redis.execute(ADMIT,List.of("rcagent:ingestion:"+signal),
                Long.toString(limits.requestsPerWindow()),Long.toString(limits.windowSeconds()*1000L));
            if (admitted==null || (admitted!=0 && admitted!=1)) throw new IllegalStateException("Invalid admission result");
        } catch (RuntimeException unavailable) {
            reject(response,503,"INGESTION_COORDINATION_UNAVAILABLE","采集协调暂不可用，请退避重试"); return;
        }
        if (admitted==0) {
            response.setHeader("Retry-After",Integer.toString(limits.windowSeconds()));
            reject(response,429,"INGESTION_RATE_LIMITED","采集请求超过窗口预算，请退避重试"); return;
        }
        chain.doFilter(request,response);
    }
    private void reject(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(),new ApiErrors.ErrorBody(code,message));
    }
}
