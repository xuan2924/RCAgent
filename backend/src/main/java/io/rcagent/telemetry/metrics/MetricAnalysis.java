package io.rcagent.telemetry.metrics;

import io.rcagent.common.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Reset-aware analysis over already selected observations; adapters with SQL pushdown bypass this fallback. */
final class MetricAnalysis {
    private MetricAnalysis() {}

    static List<MetricQueries.CounterChange> counterChanges(List<MetricObservation> observations, int limit) {
        if (observations.size() > limit) throw truncated();
        var grouped = new LinkedHashMap<MetricIdentity, List<MetricObservation>>();
        for (var observation : observations) grouped.computeIfAbsent(observation.identity(), key -> new ArrayList<>()).add(observation);
        return grouped.entrySet().stream().map(entry -> counterChange(entry.getKey(), entry.getValue())).toList();
    }

    static MetricQueries.CounterChange counterChange(MetricIdentity identity, List<MetricObservation> observations) {
        // Storage keeps millisecond precision: cumulative points inside one millisecond collapse to their highest value.
        var latestPerMillisecond = new TreeMap<Instant, MetricQueries.Point>();
        for (var observation : observations)
            latestPerMillisecond.merge(observation.timestamp(), new MetricQueries.Point(observation.timestamp(), observation.value(), observation.sampleCount(), false),
                    (left, right) -> right.value() >= left.value() ? right : left);
        var points = List.copyOf(latestPerMillisecond.values());
        double increase = 0; int resets = 0;
        for (int i = 1; i < points.size(); i++) {
            var previous = points.get(i - 1); var current = points.get(i);
            if (current.value() < previous.value()) { increase += current.value(); resets++; }
            else increase += current.value() - previous.value();
        }
        if (points.size() < 2) return new MetricQueries.CounterChange(identity, null, null, 0, points.size());
        double seconds = Duration.between(points.getFirst().timestamp(), points.getLast().timestamp()).toMillis() / 1000.0;
        return new MetricQueries.CounterChange(identity, increase, increase / seconds, resets, points.size());
    }

    static List<MetricQueries.GaugeMean> gaugeMeans(List<MetricObservation> observations, int limit) {
        if (observations.size() > limit) throw truncated();
        var grouped = new LinkedHashMap<MetricIdentity, List<MetricObservation>>();
        for (var observation : observations) grouped.computeIfAbsent(observation.identity(), key -> new ArrayList<>()).add(observation);
        return grouped.entrySet().stream().map(entry -> new MetricQueries.GaugeMean(entry.getKey(),
                entry.getValue().stream().mapToDouble(MetricObservation::value).average().orElseThrow(), entry.getValue().size())).toList();
    }

    static List<MetricStore.BucketIncrease> bucketIncreases(List<MetricObservation> observations, int limit) {
        if (observations.size() > limit) throw truncated();
        var grouped = new LinkedHashMap<MetricIdentity, List<MetricObservation>>();
        for (var observation : observations) grouped.computeIfAbsent(observation.identity(), key -> new ArrayList<>()).add(observation);
        // Buckets for one histogram must carry the same sample timestamps; otherwise the increase is not comparable.
        var windows = new HashMap<MetricIdentity, List<Instant>>();
        for (var entry : grouped.entrySet()) {
            var identity = new MetricIdentity(entry.getKey().service(), entry.getKey().instance(), entry.getKey().name(),
                    entry.getKey().kind(), entry.getKey().unit(), withoutLe(entry.getKey().labels()));
            var times = entry.getValue().stream().map(MetricObservation::timestamp).sorted().toList();
            var previous = windows.putIfAbsent(identity, times);
            if (previous != null && !previous.equals(times)) throw invalidHistogram("桶样本时间不对齐，拒绝估算分位数");
        }
        return grouped.entrySet().stream().map(entry -> {
            var change = counterChange(entry.getKey(), entry.getValue());
            Instant first = entry.getValue().stream().map(MetricObservation::timestamp).min(Instant::compareTo).orElseThrow();
            Instant last = entry.getValue().stream().map(MetricObservation::timestamp).max(Instant::compareTo).orElseThrow();
            return new MetricStore.BucketIncrease(entry.getKey(), change.increase(), change.samples(), first, last);
        }).toList();
    }

    static List<MetricQueries.Quantiles> quantiles(List<MetricStore.BucketIncrease> buckets) {
        var groups = new LinkedHashMap<MetricIdentity, TreeMap<Double, Double>>();
        for (var bucket : buckets) {
            if (bucket.increase() == null) continue;
            var labels = new TreeMap<>(bucket.identity().labels());
            String le = labels.remove("le");
            double bound;
            try { bound = "+Inf".equals(le) ? Double.POSITIVE_INFINITY : Double.parseDouble(le); }
            catch (NullPointerException | NumberFormatException e) { throw invalidHistogram("桶边界无效"); }
            if (Double.isNaN(bound) || bound < 0) throw invalidHistogram("仅支持非负显式桶");
            var identity = new MetricIdentity(bucket.identity().service(), bucket.identity().instance(), bucket.identity().name(),
                    bucket.identity().kind(), bucket.identity().unit(), labels);
            groups.computeIfAbsent(identity, key -> new TreeMap<>()).put(bound, bucket.increase());
        }
        return groups.entrySet().stream().map(entry -> new MetricQueries.Quantiles(entry.getKey(),
                quantile(entry.getValue(), .5), quantile(entry.getValue(), .95), quantile(entry.getValue(), .99))).toList();
    }

    private static Double quantile(TreeMap<Double, Double> buckets, double q) {
        if (!buckets.containsKey(Double.POSITIVE_INFINITY)) return null;
        double total = buckets.lastEntry().getValue(), previousCount = 0, previousBound = 0;
        for (double count : buckets.values()) {
            if (count < previousCount) throw invalidHistogram("累计桶不单调");
            previousCount = count;
        }
        previousCount = 0;
        if (total <= 0) return null;
        for (var bucket : buckets.entrySet()) {
            if (bucket.getValue() >= total * q && bucket.getValue() > previousCount) {
                if (!Double.isFinite(bucket.getKey())) return null;
                return previousBound + (bucket.getKey() - previousBound) * (total * q - previousCount) / (bucket.getValue() - previousCount);
            }
            previousBound = bucket.getKey(); previousCount = bucket.getValue();
        }
        return null;
    }

    static Map<String, String> withoutLe(Map<String, String> labels) {
        var copy = new TreeMap<>(labels); copy.remove("le"); return copy;
    }

    private static BusinessException truncated() {
        return new BusinessException("METRIC_ANALYSIS_TRUNCATED", "样本不完整，请缩小窗口", org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
    }
    private static BusinessException invalidHistogram(String message) {
        return new BusinessException("INVALID_HISTOGRAM", message, org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
