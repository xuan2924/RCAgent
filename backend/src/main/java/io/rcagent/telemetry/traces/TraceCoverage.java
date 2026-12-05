package io.rcagent.telemetry.traces;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;

/** Population coverage is distinct from structural gaps within the returned Span set. */
public record TraceCoverage(
        @Schema(requiredMode = REQUIRED, allowableValues = {"UNKNOWN"}) String populationCoverage,
        @Schema(requiredMode = REQUIRED, allowableValues = {"UNKNOWN"}) String historicalPolicy,
        @Schema(requiredMode = REQUIRED) boolean samplingPossible,
        @Schema(requiredMode = REQUIRED) boolean requestTotalsAvailable,
        @Schema(requiredMode = REQUIRED) String notice) {
    private static final TraceCoverage UNKNOWN=new TraceCoverage("UNKNOWN","UNKNOWN",true,false,
            "可能受尾部或上游采样影响；等待窗口、迟到 Span、缓存压力及采集延迟都可能造成缺失。空结果不证明没有请求，观测计数不是请求总量；历史采样策略与实际保留比例未确认。");
    public static TraceCoverage unknown() { return UNKNOWN; }
}
