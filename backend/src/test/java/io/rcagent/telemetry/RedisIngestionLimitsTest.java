package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RedisIngestionLimitsTest {
    @Test void parallelRequestsUseOneAtomicScriptWithBoundedIdentityAndWindowBudget() throws Exception {
        var redis=mock(StringRedisTemplate.class);
        var count=new AtomicInteger();
        when(redis.execute(any(RedisScript.class),anyList(),anyString(),anyString())).thenAnswer(call -> {
            RedisScript<Long> script=call.getArgument(0);
            assertThat(script.getScriptAsString()).contains("redis.call('INCR', KEYS[1])", "redis.call('PEXPIRE', KEYS[1], ARGV[2])");
            assertThat((List<String>)call.getArgument(1)).containsExactly("rcagent:ingestion:logs");
            assertThat((String)call.getArgument(2)).isEqualTo("3");
            assertThat((String)call.getArgument(3)).isEqualTo("10000");
            // Atomic Redis boundary substitute, not evidence that a real Redis server ran Lua.
            return count.getAndUpdate(n -> Math.min(3,n+1))<3 ? 1L : 0L;
        });
        var filter=new RedisIngestionLimits(redis,new IngestionLimitProperties(10,3),new ObjectMapper());
        try(var pool=new ThreadPoolExecutor(4,4,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(20))) {
            var results=new java.util.ArrayList<Future<Integer>>();
            for(int i=0;i<20;i++) results.add(pool.submit(() -> request(filter)));
            var statuses=new java.util.ArrayList<Integer>();
            for(var result:results) statuses.add(result.get(5,TimeUnit.SECONDS));
            assertThat(statuses.stream().filter(s -> s==202).count()).isEqualTo(3);
            assertThat(statuses.stream().filter(s -> s==429).count()).isEqualTo(17);
        }
        count.set(0); // Simulated TTL expiry.
        assertThat(request(filter)).isEqualTo(202);
    }
    private int request(RedisIngestionLimits filter) throws Exception {
        var request=new MockHttpServletRequest("POST","/api/ingest/logs");
        var response=new MockHttpServletResponse();
        filter.doFilter(request,response,(req,res) -> ((jakarta.servlet.http.HttpServletResponse)res).setStatus(202));
        return response.getStatus();
    }
}
