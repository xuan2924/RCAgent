package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.util.List;

/** Separate from fail-open read caches: admission must fail explicitly when unavailable. */
@Component
public class DiagnosticRateLimit {
    private final StringRedisTemplate redis;
    public DiagnosticRateLimit(StringRedisTemplate redis) { this.redis=redis; }
    public void admit(String user, String requestId) {
        Long retry;
        String bucket = "rcagent:diagnostic:tb:" + VolatileReadCache.key(user);
        try { retry=redis.execute(RedisIngestionLimits.ADMIT,List.of(bucket, bucket+":request:"+requestId),"5","0.1"); }
        catch(DataAccessException unavailable) {
            throw new BusinessException("DIAGNOSTIC_LIMIT_UNAVAILABLE","诊断限流暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
        }
        if(retry==null || retry<0) throw new BusinessException("DIAGNOSTIC_LIMIT_UNAVAILABLE","诊断限流响应无效",HttpStatus.SERVICE_UNAVAILABLE);
        if(retry>0) throw new BusinessException("DIAGNOSTIC_RATE_LIMITED","诊断请求超过预算，请退避重试",HttpStatus.TOO_MANY_REQUESTS);
    }
}
