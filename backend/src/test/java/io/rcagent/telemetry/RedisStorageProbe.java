package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.JsonNode;
import io.lettuce.core.ClientOptions;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.*;
import org.springframework.data.redis.core.*;
import org.springframework.mock.web.*;
import org.testcontainers.containers.GenericContainer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static io.rcagent.telemetry.BackendStorageBenchmarkIT.*;

/** Uses real Redis TIME, SLOWLOG and the actual ingress filter, not mocked Redis replies. */
final class RedisStorageProbe {
    record Reply(int status,int retrySeconds){}
    record Attempt(long beforeRedisMs,long afterRedisMs,long filterUs,Reply reply){}
    static Reply request(RedisIngestionLimits filter,String signal){
        var response=new MockHttpServletResponse();try {
            filter.doFilter(new MockHttpServletRequest("POST","/api/ingest/"+signal),response,(q,s)->((HttpServletResponse)s).setStatus(202));
        } catch(Exception e){throw new AssertionError(e);}
        String retry=response.getHeader("Retry-After");return new Reply(response.getStatus(),retry==null?0:Integer.parseInt(retry));
    }
    static long serverMs(StringRedisTemplate redis){return Objects.requireNonNull(redis.execute((RedisCallback<Long>) c->c.serverCommands().time()));}
    static <T>List<Future<T>> submit(ThreadPoolExecutor pool,int n,IntFunction<T> action) {
        var start=new CountDownLatch(1);var out=new ArrayList<Future<T>>();
        for(int i=0;i<n;i++){int ix=i;out.add(pool.submit(()->{if(!start.await(5,TimeUnit.SECONDS))throw new AssertionError("start timeout");return action.apply(ix);}));}
        start.countDown();return out;
    }
    static <T>List<T> all(List<Future<T>> futures)throws Exception{var values=new ArrayList<T>();for(var f:futures)values.add(f.get(20,TimeUnit.SECONDS));return values;}
    static String cli(GenericContainer<?> redis,String... args)throws Exception{var cmd=new ArrayList<>(List.of("redis-cli","--json"));cmd.addAll(List.of(args));var r=redis.execInContainer(cmd.toArray(String[]::new));assertThat(r.getExitCode()).isZero();return r.getStdout();}
    void measure(GenericContainer<?> container,String password,Supplier<String> source)throws Exception{
        var cfg=new RedisStandaloneConfiguration(container.getHost(),container.getMappedPort(6379));cfg.setPassword(password);
        var lettuce=LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2))
                .clientOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build()).build();
        var factory=new LettuceConnectionFactory(cfg,lettuce);var threads=new CopyOnWriteArrayList<Thread>();
        var pool=new ThreadPoolExecutor(16,16,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(512),r->{var t=new Thread(r);threads.add(t);return t;});
        try {
            factory.afterPropertiesSet();var redis=new StringRedisTemplate(factory);
            var filter=new RedisIngestionLimits(redis,new IngestionLimitProperties(3600,100),JSON);
            assertThat(request(filter,"metrics").status).isEqualTo(202); // compile script; different bucket
            cli(container,"CONFIG","SET","slowlog-max-len","12000");cli(container,"CONFIG","SET","slowlog-log-slower-than","0");cli(container,"SLOWLOG","RESET");
            var attempts=all(submit(pool,500,i->{long low=serverMs(redis);long n=System.nanoTime();var reply=request(filter,"logs");long elapsed=System.nanoTime()-n;return new Attempt(low,serverMs(redis),elapsed/1000,reply);}));
            var state=redis.opsForHash().entries("rcagent:ingestion:tb:logs");long last=Long.parseLong(state.get("last").toString());
            var success=attempts.stream().filter(a->a.reply.status==202).count();assertThat(success).isEqualTo(100);
            double remaining=Double.parseDouble(state.get("tokens").toString());long first=last-Math.round(remaining*36000);
            long low=attempts.stream().mapToLong(Attempt::beforeRedisMs).min().orElseThrow(),high=attempts.stream().mapToLong(Attempt::afterRedisMs).max().orElseThrow();
            assertThat(first).isBetween(low,high);assertThat(high-low).isLessThan(36000);
            for(var a:attempts)if(a.reply.status!=202){assertThat(a.reply.status).isEqualTo(429);
                int min=(int)Math.max(1,Math.ceil((first+36000-a.afterRedisMs)/1000.0)),max=(int)Math.max(1,Math.ceil((first+36000-a.beforeRedisMs)/1000.0));assertThat(a.reply.retrySeconds).isBetween(min,max);
            }else assertThat(a.reply.retrySeconds).isZero();
            var slow=JSON.readTree(cli(container,"SLOWLOG","GET","12000"));var evalUs=new ArrayList<Long>();
            for(JsonNode row:slow){var argv=row.get(3);if(argv.size()>3 && "EVALSHA".equalsIgnoreCase(argv.get(0).asText()) && "rcagent:ingestion:tb:logs".equals(argv.get(3).asText()))evalUs.add(row.get(2).asLong());}
            assertThat(evalUs).hasSize(500);save("redis-burst.json",Map.of("capacity",100,"windowSeconds",3600,"accepted",success,"timeSpanMs",high-low,"serverEvalUs",evalUs,"attempts",attempts));
            container.stop(); // exclusively owned disposable instance, never stop a project service
            var denied=all(submit(pool,16,i->request(filter,"logs")));assertThat(denied).allMatch(r->r.status==503&&r.retrySeconds==0);
            var direct=new AtomicInteger();var permits=new Semaphore(4); // respect the CH adapter's four read permits
            var baseline=all(submit(pool,16,i->{permits.acquireUninterruptibly();try{direct.incrementAndGet();return source.get();}finally{permits.release();}}));
            assertThat(baseline).hasSize(16).containsOnly("100000");
            var cache=new VolatileReadCache(redis);var loads=new AtomicInteger();var release=new CountDownLatch(1);
            var reads=submit(pool,16,i->cache.read("same:log-window",()->{loads.incrementAndGet();try{if(!release.await(12,TimeUnit.SECONDS))throw new AssertionError("source gate");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}return source.get();}));
            try {await().atMost(Duration.ofSeconds(10)).until(()->threads.stream().filter(RedisStorageProbe::waitingOnSharedRead).count()==15&&loads.get()==1);}finally{release.countDown();}
            var results=all(reads);assertThat(results).containsExactlyElementsOf(baseline);assertThat(loads).hasValue(1);
            save("redis-outage.json",Map.of("redisStopped",true,"admissionStatus",denied,"directOriginReads",direct.get(),"coalescedOriginReads",loads.get(),"cacheResults",results));
        } finally {pool.shutdownNow();pool.awaitTermination(10,TimeUnit.SECONDS);factory.destroy();}
    }
    private static boolean waitingOnSharedRead(Thread t){var s=t.getStackTrace();for(int i=1;i<s.length;i++)if(s[i].getClassName().equals(VolatileReadCache.class.getName())&&s[i-1].getClassName().equals(CompletableFuture.class.getName())&&s[i-1].getMethodName().equals("get"))return true;return false;}
}
