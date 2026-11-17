package io.rcagent.remediation;

/** A single observed recovery condition; missing samples never imply a pass. */
public record CriterionResult(
        String name,
        String service,
        String metricName,
        Double observedValue,
        Double threshold,
        int sampleCount,
        String status,
        String reason) {}
