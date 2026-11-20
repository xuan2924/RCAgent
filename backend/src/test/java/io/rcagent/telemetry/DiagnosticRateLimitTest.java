package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiagnosticRateLimitTest {
    @Test void admissionDistinguishesCapacityFromUnavailableCoordination() {
        var redis=mock(StringRedisTemplate.class);
        var limit=new DiagnosticRateLimit(redis);
        when(redis.execute(eq(RedisIngestionLimits.ADMIT),anyList(),eq("5"),eq("0.1"))).thenReturn(0L,10L);
        limit.admit("admin", "a");
        assertThatThrownBy(() -> limit.admit("admin", "b")).isInstanceOfSatisfying(BusinessException.class,e -> assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        when(redis.execute(eq(RedisIngestionLimits.ADMIT),anyList(),eq("5"),eq("0.1"))).thenThrow(new RedisConnectionFailureException("offline"));
        assertThatThrownBy(() -> limit.admit("admin", "c")).isInstanceOfSatisfying(BusinessException.class,e -> assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
