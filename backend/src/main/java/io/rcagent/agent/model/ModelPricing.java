package io.rcagent.agent.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Per-model token prices. A failover run may be answered by the backup model, so charging every
 * token at the primary price would make the ledger untruthful. Cache-hit input tokens are priced
 * separately when the provider reports them.
 */
public record ModelPricing(String primaryModel, Price primary, String backupModel, Price backup) {
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    public record Price(BigDecimal input, BigDecimal output, BigDecimal cacheHitInput) {
        public Price {
            if (input == null
                    || output == null
                    || cacheHitInput == null
                    || input.signum() < 0
                    || output.signum() < 0
                    || cacheHitInput.signum() < 0)
                throw new IllegalArgumentException("Invalid model price");
        }

        BigDecimal cost(Integer inputTokens, Integer outputTokens, Integer cacheHitTokens) {
            if (inputTokens == null || outputTokens == null)
                throw new IllegalArgumentException("Unknown token usage has no price");
            int inputCount = Math.max(0, inputTokens);
            int outputCount = Math.max(0, outputTokens);
            int hit =
                    cacheHitTokens == null || cacheHitTokens < 0
                            ? 0
                            : Math.min(cacheHitTokens, inputCount);
            int miss = inputCount - hit;
            return BigDecimal.valueOf(miss)
                    .multiply(input)
                    .add(BigDecimal.valueOf(hit).multiply(cacheHitInput))
                    .add(BigDecimal.valueOf(outputCount).multiply(output))
                    .divide(MILLION, 8, RoundingMode.HALF_UP);
        }

        BigDecimal worstCase(long totalTokens) {
            return BigDecimal.valueOf(Math.max(0, totalTokens))
                    .multiply(input.max(output).max(cacheHitInput))
                    .divide(MILLION, 8, RoundingMode.HALF_UP);
        }
    }

    public ModelPricing {
        primary = Objects.requireNonNull(primary);
        backup = Objects.requireNonNull(backup);
        primaryModel = primaryModel == null ? "" : primaryModel;
        backupModel = backupModel == null ? "" : backupModel;
    }

    public BigDecimal costOf(
            String model, Integer inputTokens, Integer outputTokens, Integer cacheHitTokens) {
        return priceFor(model).cost(inputTokens, outputTokens, cacheHitTokens);
    }

    public BigDecimal worstCaseCostOf(String model, long totalTokens) {
        return priceFor(model).worstCase(totalTokens);
    }

    private Price priceFor(String model) {
        if (model != null && !model.isBlank()) {
            if (model.equals(primaryModel)) return primary;
            if (model.equals(backupModel)) return backup;
        }
        // Unknown provider: charge the most expensive known rate rather than under-reporting.
        return new Price(
                primary.input().max(backup.input()),
                primary.output().max(backup.output()),
                primary.cacheHitInput().max(backup.cacheHitInput()));
    }
}
