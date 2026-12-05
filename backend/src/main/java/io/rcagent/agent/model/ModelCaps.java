package io.rcagent.agent.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Per-run hard limits for model usage. Prices are deployment estimates, not provider billing. */
public record ModelCaps(
        long maxTotalTokens,
        BigDecimal maxCostUsd,
        BigDecimal inputCostUsdPerMillion,
        BigDecimal outputCostUsdPerMillion) {
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    public ModelCaps {
        if (maxTotalTokens < 1
                || maxCostUsd == null
                || maxCostUsd.signum() <= 0
                || inputCostUsdPerMillion == null
                || inputCostUsdPerMillion.signum() < 0
                || outputCostUsdPerMillion == null
                || outputCostUsdPerMillion.signum() < 0) {
            throw new IllegalArgumentException("Invalid model caps");
        }
    }

    public static ModelCaps defaults() {
        return new ModelCaps(
                200_000, new BigDecimal("1.00"), new BigDecimal("0.27"), new BigDecimal("1.10"));
    }

    public BigDecimal costOf(Integer inputTokens, Integer outputTokens) {
        if (inputTokens == null || outputTokens == null)
            throw new IllegalArgumentException("Unknown token usage has no price");
        return BigDecimal.valueOf(inputTokens)
                .multiply(inputCostUsdPerMillion)
                .add(BigDecimal.valueOf(outputTokens).multiply(outputCostUsdPerMillion))
                .divide(MILLION, 8, RoundingMode.HALF_UP);
    }

    /** Conservative price when only a total is reported and the input/output split is unknown. */
    public BigDecimal worstCaseCostOf(long totalTokens) {
        return BigDecimal.valueOf(Math.max(0, totalTokens))
                .multiply(inputCostUsdPerMillion.max(outputCostUsdPerMillion))
                .divide(MILLION, 8, RoundingMode.HALF_UP);
    }
}
