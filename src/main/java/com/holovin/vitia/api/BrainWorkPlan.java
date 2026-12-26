package com.holovin.vitia.api;

/**
 * Fixed compatibility parameters for legacy physical helpers.
 * No external policy provider is loaded and these values cannot authorize edits
 * or override Core admission. Remove remaining consumers during adapter migration.
 */
public record BrainWorkPlan(
        int refugeScanBatch, int refugeRetryMillis, int cacheFailureRetryMillis,
        int mineEntranceScanBatch, int mineEntranceScanRetryMillis, int mineEntranceFailureRetryMillis,
        int minePassageLengthWeight, int minePassageTravelWeight,
        int explorationVisitWeight, int frontierRetryTicks, int explorationDirectionBias) {
    public static final BrainWorkPlan DEFAULT = new BrainWorkPlan(48, 10000, 45000,
            36, 150, 30000, 1, 1, 5, 40, 1);
}
