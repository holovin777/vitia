package com.holovin.vitia;

import com.holovin.vitia.api.BrainWorkPlan;

/** Validate a complete immutable domain plan before the tick thread can see it. */
final class BrainWork {
    private BrainWork() {}

    static BrainWorkPlan validate(BrainWorkPlan plan) {
        if (plan == null) throw new IllegalArgumentException("Missing domain plan");
        range(plan.refugeScanBatch(), 12, 48);
        range(plan.refugeRetryMillis(), 10000, 30000);
        range(plan.cacheFailureRetryMillis(), 45000, 120000);
        range(plan.mineEntranceScanBatch(), 12, 36);
        range(plan.mineEntranceScanRetryMillis(), 150, 600);
        range(plan.mineEntranceFailureRetryMillis(), 30000, 120000);
        range(plan.minePassageLengthWeight(), 1, 3);
        range(plan.minePassageTravelWeight(), 1, 3);
        range(plan.explorationVisitWeight(), 3, 10);
        range(plan.frontierRetryTicks(), 40, 120);
        range(plan.explorationDirectionBias(), 0, 3);
        return plan;
    }

    private static void range(int value, int min, int max) {
        if (value < min || value > max) throw new IllegalArgumentException("Unsafe domain policy");
    }

    static String describe(BrainWorkPlan p) {
        return "Brain domain policy: refugeBatch=" + p.refugeScanBatch() + ", refugeRetryMs=" + p.refugeRetryMillis()
                + ", cacheRetryMs=" + p.cacheFailureRetryMillis()
                + " | Brain mine policy: entryBatch=" + p.mineEntranceScanBatch()
                + ", scanRetryMs=" + p.mineEntranceScanRetryMillis() + ", failureRetryMs=" + p.mineEntranceFailureRetryMillis()
                + ", passageLengthWeight=" + p.minePassageLengthWeight() + ", passageTravelWeight=" + p.minePassageTravelWeight()
                + " | Brain navigation policy: revisitWeight=" + p.explorationVisitWeight()
                + ", frontierRetryTicks=" + p.frontierRetryTicks() + ", directionBias=" + p.explorationDirectionBias();
    }
}
