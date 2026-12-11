package com.holovin.vitia;

final class SupplyPolicy {
    private SupplyPolicy() {}

    static int ironGoal(int carried, int stored, boolean bucket) {
        return bucket ? carried : Math.max(carried, 3 - stored);
    }

    static int fuelGoal(int torches, int target, int storedFuel) {
        return Math.max(0, (target - torches + 3) / 4 - storedFuel);
    }

    static int gain(int before, int after, int goal) {
        return Math.max(0, Math.min(after, goal) - before);
    }

    static boolean lowReserve(double hunger, int food, double exitCost, boolean starter, boolean deep) {
        return hunger <= 10 && food < 5 || hunger + food < exitCost + 12
                || !starter && food < (deep ? Math.max(25, Math.ceil(exitCost + 15)) : 10);
    }

    static int breadToPack(int available, boolean home, int food, int goal) {
        int surplus = Math.max(0, available - (home ? 2 : 0));
        return Math.min(surplus, Math.max(0, (goal - food + 4) / 5));
    }

    static boolean needsLogs(int logs, int boards, int torches, int target, int fuel) {
        return logs < 2 && (boards < 16 || (torches < target && fuel == 0));
    }

    static boolean retryScan(long now, long deadline, long lastScan, double distanceSquared) {
        return now >= deadline || (now - lastScan >= 5000 && distanceSquared >= 64);
    }
}
