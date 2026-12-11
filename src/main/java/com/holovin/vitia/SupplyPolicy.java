package com.holovin.vitia;

final class SupplyPolicy {
    private SupplyPolicy() {}

    static int ironGoal(int carried, int stored, boolean bucket) {
        return bucket ? carried : Math.max(carried, 3 - stored);
    }

    static boolean needsLogs(int logs, int boards, int torches, int target, int fuel) {
        return logs < 2 && (boards < 16 || (torches < target && fuel == 0));
    }

    static boolean retryScan(long now, long deadline, long lastScan, double distanceSquared) {
        return now >= deadline || (now - lastScan >= 5000 && distanceSquared >= 64);
    }
}
