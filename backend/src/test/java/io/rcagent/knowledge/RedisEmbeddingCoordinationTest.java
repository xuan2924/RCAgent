package io.rcagent.knowledge;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Adapter protocol only; real Lua atomicity and TTL require the authorized Redis check. */
class RedisEmbeddingCoordinationTest {
    @Test void acquireAndReleaseUseOneBoundedKeyAndOwnerConditionalScripts() {
        var redis=mock(StringRedisTemplate.class);
        var scripts=new java.util.ArrayList<String>();
        UUID owner=UUID.randomUUID();
        when(redis.execute(any(RedisScript.class),anyList(),anyString())).thenAnswer(call -> {
            scripts.add(((RedisScript<?>)call.getArgument(0)).getScriptAsString());
            assertThat((List<String>)call.getArgument(1)).containsExactly("rcagent:embedding:generation");
            assertThat((String)call.getArgument(2)).isEqualTo(owner.toString());
            return scripts.size()==1 ? 1L : 0L;
        });
        var coordination=new RedisEmbeddingCoordination(redis);
        assertThat(coordination.acquire(owner)).isTrue();
        assertThat(coordination.owned(owner)).isFalse();
        coordination.release(owner);
        assertThat(scripts.get(0)).contains("'NX', 'PX', 60000");
        assertThat(scripts.get(2)).contains("redis.call('GET', KEYS[1]) == ARGV[1]", "redis.call('DEL', KEYS[1])");
    }
}
