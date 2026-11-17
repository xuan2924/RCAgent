package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RedisIngestionLimitsTest {
    @Test void passesDerivedCapacityAndRateToSingleAtomicBucket() throws Exception {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(0L);
        var response = request(redis);
        assertThat(response.getStatus()).isEqualTo(202);
        verify(redis).execute(eq(RedisIngestionLimits.ADMIT), eq(java.util.List.of("rcagent:ingestion:tb:logs")),
                eq("3"), eq("0.3"));
        assertThat(new IngestionLimitProperties(60, 120).refillPerSecond()).isEqualTo(2);
    }

    @Test void usesDeficitDelayRatherThanWholeWindow() throws Exception {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(2L);
        var response = request(redis);
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("2");
        assertThat(response.getContentAsString()).contains("INGESTION_RATE_LIMITED");
    }

    @Test void redisFailureAndInvalidResultsFailClosed() throws Exception {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("offline")).thenReturn(null).thenReturn(-1L);
        for (int i = 0; i < 3; i++) {
            var response = request(redis);
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getHeader("Retry-After")).isNull();
        }
    }

    private MockHttpServletResponse request(StringRedisTemplate redis) throws Exception {
        var filter = new RedisIngestionLimits(redis, new IngestionLimitProperties(10, 3), new ObjectMapper());
        var response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/ingest/logs"), response,
                (req, res) -> ((jakarta.servlet.http.HttpServletResponse) res).setStatus(202));
        return response;
    }
}
