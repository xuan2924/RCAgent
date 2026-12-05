package io.rcagent.telemetry.read;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import java.time.Duration;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VolatileReadCacheTest {
    @Test void redisFailuresNeverReplaceSourceSuccessOrSourceFailure() {
        var redis=mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
        var cache=new VolatileReadCache(redis);
        assertThat(cache.read("key",() -> "source")).isEqualTo("source");
        var failure=new IllegalStateException("source failed");
        assertThatThrownBy(() -> cache.read("key",() -> { throw failure; })).isSameAs(failure);
    }
    @Test void hitsDoNotInvokeSourceAndKeysDoNotExposeQueries() {
        var redis=mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String,String> values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("cached");
        assertThat(new VolatileReadCache(redis).read("private query",() -> { throw new AssertionError(); })).isEqualTo("cached");
        assertThat(VolatileReadCache.key("private query")).doesNotContain("private query");
        when(values.get(anyString())).thenReturn(null);
        assertThat(new VolatileReadCache(redis).read("key",() -> "new")).isEqualTo("new");
        verify(values).set(VolatileReadCache.key("key"),"new",Duration.ofSeconds(20));
    }
}
