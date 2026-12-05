package io.rcagent.telemetry.read;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Disposable read acceleration only; no locks, leases or authoritative state in Redis. */
@Component
public class VolatileReadCache {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(VolatileReadCache.class);
    private final StringRedisTemplate redis;
    private final ConcurrentHashMap<String,CompletableFuture<String>> pending=new ConcurrentHashMap<>();
    public VolatileReadCache(StringRedisTemplate redis) { this.redis=redis; }
    public String read(String identity,Supplier<String> source) {
        String key=key(identity);
        try { String cached=redis.opsForValue().get(key); if(cached!=null) return cached; }
        catch(DataAccessException unavailable) { log.debug("Volatile read cache unavailable; loading authoritative source"); }
        if(pending.size()>=256) return source.get();
        var own=new CompletableFuture<String>();
        var existing=pending.putIfAbsent(key,own);
        if(existing!=null) {
            try { return existing.get(); }
            catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new io.rcagent.common.BusinessException("READ_INTERRUPTED","查询已中断",org.springframework.http.HttpStatus.CONFLICT);
            } catch(ExecutionException failure) {
                if(failure.getCause() instanceof RuntimeException runtime) throw runtime;
                if(failure.getCause() instanceof Error error) throw error;
                throw new IllegalStateException(failure.getCause());
            }
        }
        try {
            String value=source.get();
            try { redis.opsForValue().set(key,value,Duration.ofSeconds(20)); }
            catch(DataAccessException unavailable) { log.debug("Volatile cache write unavailable; returning source result"); }
            own.complete(value);
            return value;
        } catch(RuntimeException | Error failure) { own.completeExceptionally(failure); throw failure; }
        finally { pending.remove(key,own); }
    }
    static String key(String identity) {
        try { return "rcagent:volatile:v1:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
