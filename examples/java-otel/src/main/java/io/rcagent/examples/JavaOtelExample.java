package io.rcagent.examples;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.context.Scope;
import org.slf4j.LoggerFactory;

/**
 * A single ordinary operation; no fault injection, fake diagnosis, or business
 * process control.
 */
public final class JavaOtelExample {
    private JavaOtelExample() {
    }

    public static void main(String[] args) throws InterruptedException {
        var meter = GlobalOpenTelemetry.getMeter("rcagent-java-example");
        var requests = meter.counterBuilder("demo.requests").setUnit("1").build();
        var duration = meter.histogramBuilder("demo.request.duration").setUnit("s").build();
        var span = GlobalOpenTelemetry.getTracer("rcagent-java-example").spanBuilder("demo.operation").startSpan();
        long started = System.nanoTime();
        try (Scope ignored = span.makeCurrent()) {
            requests.add(1, Attributes.of(AttributeKey.stringKey("operation"), "example"));
            LoggerFactory.getLogger(JavaOtelExample.class).info("示例操作完成；这不是故障演练或诊断结论");
        } finally {
            duration.record((System.nanoTime() - started) / 1_000_000_000.0,
                    Attributes.of(AttributeKey.stringKey("operation"), "example"));
            span.end();
        }
        // Give the configured periodic metric reader time to collect. No guarantee of
        // downstream delivery.
        Thread.sleep(20_000);
    }
}
