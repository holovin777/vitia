package com.holovin.vitia.api;

/**
 * API 4 domain policy. A value affects only the next optional probe or decision;
 * it cannot authorize an edit, waive safety checks, or replace a committed route.
 * Units and conservative core limits are documented in docs/BRAIN.md.
 */
public record BrainWorkPlan(
        int refugeScanBatch, int refugeRetryMillis, int cacheFailureRetryMillis,
        int mineEntranceScanBatch, int mineEntranceScanRetryMillis, int mineEntranceFailureRetryMillis,
        int minePassageLengthWeight, int minePassageTravelWeight,
        int explorationVisitWeight, int frontierRetryTicks, int explorationDirectionBias) {
    public static final BrainWorkPlan DEFAULT = new BrainWorkPlan(48, 10000, 45000,
            36, 150, 30000, 1, 1, 5, 40, 1);
}
