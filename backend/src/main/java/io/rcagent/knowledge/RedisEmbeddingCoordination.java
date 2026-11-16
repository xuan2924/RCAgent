package io.rcagent.knowledge;

import io.rcagent.common.BusinessException;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public final class RedisEmbeddingCoordination {
    private static final String KEY="rcagent:embedding:generation";
    // Twice the provider's 30s HTTP timeout; expiry never authorizes replay of uncertain work.
    private static final DefaultRedisScript<Long> ACQUIRE=new DefaultRedisScript<>(
        "if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', 60000) then return 1 else return 0 end",Long.class);
    private static final DefaultRedisScript<Long> OWNED=new DefaultRedisScript<>(
        "if redis.call('GET', KEYS[1]) == ARGV[1] then return 1 else return 0 end",Long.class);
    private static final DefaultRedisScript<Long> RELEASE=new DefaultRedisScript<>(
        "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",Long.class);
    private final StringRedisTemplate redis;
    public RedisEmbeddingCoordination(StringRedisTemplate redis) { this.redis=redis; }
    public boolean acquire(UUID owner) { return execute(ACQUIRE,owner); }
    public boolean owned(UUID owner) { return execute(OWNED,owner); }
    public void release(UUID owner) {
        try { execute(RELEASE,owner); }
        catch (BusinessException unavailable) {
            // The TTL cleans up; release failure must not erase an already durable result.
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("EMBEDDING_COORDINATION_RELEASE_UNAVAILABLE");
        }
    }
    private boolean execute(DefaultRedisScript<Long> script,UUID owner) {
        try {
            Long result=redis.execute(script,List.of(KEY),owner.toString());
            if(result==null || (result!=0 && result!=1)) throw new IllegalStateException("Invalid coordination result");
            return result==1;
        } catch(RuntimeException failure) {
            throw new BusinessException("EMBEDDING_COORDINATION_UNAVAILABLE","向量协调暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
