package io.rcagent.telemetry;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.time.*;
import java.util.*;
import java.util.function.*;

/** Bounded observation polling, not a completeness watermark or a health verdict. No transaction is held. */
public final class DataReadiness {
    public enum Signal { LOGS, METRICS, TRACES }
    public enum Availability { OBSERVED, NOT_OBSERVED, QUERY_FAILED, NOT_CHECKED }
    public enum State { WAITING, OBSERVATIONS_AVAILABLE, INSUFFICIENT_DATA, QUERY_FAILED }
    public record MetricSelection(String name,MetricKind kind) {
        public MetricSelection {
            if (name==null || !name.matches("[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") || kind==null)
                throw new BusinessException("INVALID_READINESS_QUERY","指标就绪检查需要明确指标名及类型",HttpStatus.BAD_REQUEST);
        }
    }
    public record Target(String service,Instant start,Instant end,Set<Signal> signals,MetricSelection metric) {
        public Target {
            if (service==null || !service.matches("[a-zA-Z0-9._:-]{1,128}") || !TelemetryTime.supported(start)
                    || !TelemetryTime.supportedEnd(end) || start.getNano()%1_000_000!=0 || end.getNano()%1_000_000!=0
                    || !start.isBefore(end) || Duration.between(start,end).compareTo(Duration.ofHours(24))>0
                    || signals==null || signals.isEmpty() || signals.stream().anyMatch(Objects::isNull)
                    || signals.contains(Signal.METRICS) && metric==null)
                throw new BusinessException("INVALID_READINESS_QUERY","数据就绪查询须包含合法服务、毫秒精度的递增窗口（最长24小时）及目标信号",HttpStatus.BAD_REQUEST);
            signals=Set.copyOf(signals);
        }
    }
    public record Result(State state,Target target,int attempts,long elapsedMillis,Map<Signal,Availability> observations) {
        public Result { observations=Map.copyOf(observations); }
        @JsonProperty public String source() { return "CLICKHOUSE"; }
        @JsonProperty public String coverage() { return "UNKNOWN"; }
        @JsonProperty public String notice() { return "仅检查指定窗口内是否存在观测；独立查询不证明证据到齐、告警数据全部可见或服务健康。Trace可能被采样。"; }
    }
    @FunctionalInterface public interface Probe { boolean observed(Target target,Signal signal); }
    @FunctionalInterface public interface Delay { void sleep(Duration duration) throws InterruptedException; }
    private final int maximumAttempts;
    private final Duration interval;
    private final long budgetNanos;
    private final Probe probe;
    private final Delay delay;
    private final LongSupplier ticker;
    public DataReadiness(int maximumAttempts,Duration interval,Duration retryBudget,Probe probe,Delay delay,LongSupplier ticker) {
        if (maximumAttempts<1 || maximumAttempts>5 || interval==null || interval.isZero() || interval.isNegative()
                || interval.compareTo(Duration.ofSeconds(5))>0 || retryBudget==null
                || retryBudget.compareTo(Duration.ofSeconds(1))<0 || retryBudget.compareTo(Duration.ofSeconds(60))>0)
            throw new IllegalArgumentException("Invalid bounded readiness policy");
        this.maximumAttempts=maximumAttempts; this.interval=interval; this.budgetNanos=retryBudget.toNanos();
        this.probe=Objects.requireNonNull(probe); this.delay=Objects.requireNonNull(delay); this.ticker=Objects.requireNonNull(ticker);
    }
    /** Caller supplies cancellation/lease checks and may publish progress through its own fenced event store. */
    public Result await(Target target,Runnable control,Consumer<Result> progress) throws InterruptedException {
        Objects.requireNonNull(target); Objects.requireNonNull(control); Objects.requireNonNull(progress);
        long started=ticker.getAsLong();
        var observations=new EnumMap<Signal,Availability>(Signal.class);
        int attempts=0;
        while (true) {
            check(control);
            if (attempts>0 && elapsed(started)>=budgetNanos)
                return publish(target,attempts,started,observations,true,progress);
            attempts++;
            target.signals().forEach(signal -> observations.put(signal,Availability.NOT_CHECKED));
            for (Signal signal:Signal.values()) {
                if (!target.signals().contains(signal)) continue;
                check(control);
                if (elapsed(started)>=budgetNanos) break;
                try { observations.put(signal,probe.observed(target,signal)?Availability.OBSERVED:Availability.NOT_OBSERVED); }
                catch (BusinessException unavailable) {
                    if (!Set.of("TELEMETRY_BUSY","TELEMETRY_UNAVAILABLE").contains(unavailable.code())) throw unavailable;
                    observations.put(signal,Availability.QUERY_FAILED);
                }
                check(control);
            }
            var result=publish(target,attempts,started,observations,attempts>=maximumAttempts || elapsed(started)>=budgetNanos,progress);
            if (result.state()!=State.WAITING) return result;
            long remaining=budgetNanos-elapsed(started);
            if (remaining>0) delay.sleep(Duration.ofNanos(Math.min(interval.toNanos(),remaining)));
        }
    }
    private Result publish(Target target,int attempts,long started,Map<Signal,Availability> observations,boolean exhausted,Consumer<Result> progress) {
        State state=observations.values().stream().allMatch(value -> value==Availability.OBSERVED)?State.OBSERVATIONS_AVAILABLE:
                !exhausted?State.WAITING:observations.containsValue(Availability.QUERY_FAILED)?State.QUERY_FAILED:State.INSUFFICIENT_DATA;
        var result=new Result(state,target,attempts,elapsed(started)/1_000_000,observations);
        progress.accept(result); return result;
    }
    private long elapsed(long started) { return ticker.getAsLong()-started; }
    private static void check(Runnable control) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Readiness check interrupted");
        control.run();
    }
}
