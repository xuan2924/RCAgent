package collector_test

import (
	"context"
	"os"
	"strings"
	"testing"
	"time"

	tail "github.com/open-telemetry/opentelemetry-collector-contrib/processor/tailsamplingprocessor"
	"github.com/stretchr/testify/require"
	"go.opentelemetry.io/collector/component/componenttest"
	"go.opentelemetry.io/collector/confmap"
	"go.opentelemetry.io/collector/confmap/provider/envprovider"
	"go.opentelemetry.io/collector/confmap/provider/fileprovider"
	"go.opentelemetry.io/collector/consumer/consumertest"
	"go.opentelemetry.io/collector/pdata/pcommon"
	"go.opentelemetry.io/collector/pdata/ptrace"
	"go.opentelemetry.io/collector/processor"
	"go.opentelemetry.io/collector/processor/processortest"
)

// Only the upstream in-memory processor runs: no receiver, listener, exporter or service.
func configuration(t *testing.T, overrides ...map[string]string) *tail.Config {
	t.Helper()
	for _, key := range []string{"TAIL_DECISION_WAIT", "TAIL_NUM_TRACES", "TAIL_MAX_TRACE_BYTES", "TAIL_SAMPLED_CACHE_SIZE", "TAIL_DROPPED_CACHE_SIZE", "TAIL_SLOW_MS", "TAIL_NORMAL_PERCENT"} {
		t.Setenv(key, "") // registers restoration of the original process environment
		require.NoError(t, os.Unsetenv(key))
	}
	for _, values := range overrides {
		for key, value := range values {
			t.Setenv(key, value)
		}
	}
	resolver, err := confmap.NewResolver(confmap.ResolverSettings{
		URIs:              []string{"file:../../deploy/otel/tail-sampling.yml"},
		ProviderFactories: []confmap.ProviderFactory{fileprovider.NewFactory(), envprovider.NewFactory()},
		DefaultScheme:     "env",
	})
	require.NoError(t, err)
	t.Cleanup(func() { require.NoError(t, resolver.Shutdown(context.Background())) })
	resolved, err := resolver.Resolve(context.Background())
	require.NoError(t, err)
	section, err := resolved.Sub("processors::tail_sampling")
	require.NoError(t, err)
	cfg := tail.NewFactory().CreateDefaultConfig().(*tail.Config)
	require.NoError(t, section.Unmarshal(cfg))
	require.NoError(t, cfg.Validate())
	return cfg
}

func TestNormalRetentionIsConfigurable(t *testing.T) {
	processor, sink := startProcessor(t, configuration(t, map[string]string{"TAIL_NORMAL_PERCENT": "100"}))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(4, 1, time.Millisecond, false)))
	require.Eventually(t, func() bool { return sink.SpanCount() == 1 }, 5*time.Second, 10*time.Millisecond)
}

func TestOversizedErrorTraceCanBeDropped(t *testing.T) {
	cfg := configuration(t)
	cfg.MaximumTraceSizeBytes = 256
	processor, sink := startProcessor(t, cfg)
	oversized := observation(5, 1, time.Millisecond, true)
	oversized.ResourceSpans().At(0).ScopeSpans().At(0).Spans().At(0).Attributes().PutStr("payload", strings.Repeat("x", 300))
	require.NoError(t, processor.ConsumeTraces(context.Background(), oversized))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(6, 1, time.Millisecond, true)))
	require.Eventually(t, func() bool { return sink.SpanCount() == 1 }, 5*time.Second, 10*time.Millisecond)
	require.Equal(t, pcommon.TraceID{15: 6}, sink.AllTraces()[0].ResourceSpans().At(0).ScopeSpans().At(0).Spans().At(0).TraceID())
	require.Never(t, func() bool { return sink.SpanCount() > 1 }, 1500*time.Millisecond, 10*time.Millisecond)
}

func TestCapacityEvictsPendingErrorRatherThanPromisingFullRetention(t *testing.T) {
	cfg := configuration(t)
	cfg.NumTraces = 1
	processor, sink := startProcessor(t, cfg)
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(7, 1, time.Millisecond, true)))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(8, 1, time.Millisecond, true)))
	require.Eventually(t, func() bool { return sink.SpanCount() == 1 }, 5*time.Second, 10*time.Millisecond)
	require.Equal(t, pcommon.TraceID{15: 8}, sink.AllTraces()[0].ResourceSpans().At(0).ScopeSpans().At(0).Spans().At(0).TraceID())
	require.Never(t, func() bool { return sink.SpanCount() > 1 }, 1500*time.Millisecond, 10*time.Millisecond)
}

func TestMergedPipelineRetainsAuthenticationAndExporters(t *testing.T) {
	t.Setenv("INGESTION_TOKEN", "unit-test-placeholder-not-a-real-token")
	resolver, err := confmap.NewResolver(confmap.ResolverSettings{
		URIs:              []string{"file:../../deploy/otel/collector.yml", "file:../../deploy/otel/tail-sampling.yml"},
		ProviderFactories: []confmap.ProviderFactory{fileprovider.NewFactory(), envprovider.NewFactory()}, DefaultScheme: "env",
	})
	require.NoError(t, err)
	t.Cleanup(func() { require.NoError(t, resolver.Shutdown(context.Background())) })
	merged, err := resolver.Resolve(context.Background())
	require.NoError(t, err)
	traces, err := merged.Sub("service::pipelines::traces")
	require.NoError(t, err)
	require.Equal(t, []any{"memory_limiter", "transform/governance", "tail_sampling", "batch"}, traces.ToStringMap()["processors"])
	require.ElementsMatch(t, []string{"otlp"}, traces.ToStringMap()["receivers"])
	require.ElementsMatch(t, []string{"kafka"}, traces.ToStringMap()["exporters"])
	logs, err := merged.Sub("service::pipelines::logs")
	require.NoError(t, err)
	require.Equal(t, []any{"memory_limiter", "transform/governance", "batch"}, logs.ToStringMap()["processors"])
	auth, err := merged.Sub("receivers::otlp::protocols::http::auth")
	require.NoError(t, err)
	require.Equal(t, "bearertokenauth", auth.ToStringMap()["authenticator"])
}

func TestDeploymentPolicies(t *testing.T) {
	cfg := configuration(t)
	require.Equal(t, 10*time.Second, cfg.DecisionWait)
	require.EqualValues(t, 512, cfg.NumTraces)
	require.EqualValues(t, 131072, cfg.MaximumTraceSizeBytes)
	require.True(t, cfg.DropPendingTracesOnShutdown)
	require.Len(t, cfg.PolicyCfgs, 3)
	require.Equal(t, []string{"ERROR"}, cfg.PolicyCfgs[0].StatusCodeCfg.StatusCodes)
	require.EqualValues(t, 1000, cfg.PolicyCfgs[1].LatencyCfg.ThresholdMs)
	require.Equal(t, float64(10), cfg.PolicyCfgs[2].ProbabilisticCfg.SamplingPercentage)
}

func observation(trace, span byte, duration time.Duration, failed bool) ptrace.Traces {
	data := ptrace.NewTraces()
	item := data.ResourceSpans().AppendEmpty().ScopeSpans().AppendEmpty().Spans().AppendEmpty()
	item.SetTraceID(pcommon.TraceID{15: trace})
	item.SetSpanID(pcommon.SpanID{7: span})
	item.SetName("fixed-sample")
	start := time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC)
	item.SetStartTimestamp(pcommon.NewTimestampFromTime(start))
	item.SetEndTimestamp(pcommon.NewTimestampFromTime(start.Add(duration)))
	if failed {
		item.Status().SetCode(ptrace.StatusCodeError)
	}
	return data
}

func startProcessor(t *testing.T, cfg *tail.Config) (processor.Traces, *consumertest.TracesSink) {
	t.Helper()
	cfg.DecisionWait = time.Second // bounded unit-test clock; deployment policy remains otherwise unchanged
	factory := tail.NewFactory()
	sink := new(consumertest.TracesSink)
	processor, err := factory.CreateTraces(context.Background(), processortest.NewNopSettings(factory.Type()), cfg, sink)
	require.NoError(t, err)
	require.NoError(t, processor.Start(context.Background(), componenttest.NewNopHost()))
	t.Cleanup(func() { require.NoError(t, processor.Shutdown(context.Background())) })
	return processor, sink
}

func TestErrorsSlowNormalAndLateDecisions(t *testing.T) {
	processor, sink := startProcessor(t, configuration(t, map[string]string{"TAIL_NORMAL_PERCENT": "0"}))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(1, 1, time.Millisecond, true)))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(2, 1, 2*time.Second, false)))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(3, 1, time.Millisecond, false)))
	require.Eventually(t, func() bool { return sink.SpanCount() == 2 }, 5*time.Second, 10*time.Millisecond)
	// A late error cannot reverse an already-cached drop; a late span of a kept trace is forwarded.
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(3, 2, time.Millisecond, true)))
	require.NoError(t, processor.ConsumeTraces(context.Background(), observation(1, 2, time.Millisecond, false)))
	require.Eventually(t, func() bool { return sink.SpanCount() == 3 }, 5*time.Second, 10*time.Millisecond)
	require.Never(t, func() bool { return sink.SpanCount() > 3 }, 1500*time.Millisecond, 10*time.Millisecond)
	for _, batch := range sink.AllTraces() {
		for i := 0; i < batch.ResourceSpans().Len(); i++ {
			scopes := batch.ResourceSpans().At(i).ScopeSpans()
			for j := 0; j < scopes.Len(); j++ {
				spans := scopes.At(j).Spans()
				for k := 0; k < spans.Len(); k++ {
					require.NotEqual(t, pcommon.TraceID{15: 3}, spans.At(k).TraceID())
				}
			}
		}
	}
}
