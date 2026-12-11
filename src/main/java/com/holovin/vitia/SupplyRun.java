package com.holovin.vitia;

/** Session counters and the retry policy shared by all supply exit paths. */
final class SupplyRun {
    private boolean active;
    private int trips, cuts, sessionCuts, empty, misses, targetItems, sessionItems;
    private long retryAt;

    void start() {
        if (active) throw new IllegalStateException("Supply trip already active");
        trips++;
        active = true;
        cuts = targetItems = 0;
    }

    // Only call after a successful ore edit and inventory transaction.
    void oreCut(int requestedItems) {
        cuts++;
        sessionCuts++;
        targetItems += requestedItems;
        sessionItems += requestedItems;
    }

    void finish(long now) {
        if (!active) return;
        active = false;
        if (cuts == 0) empty++;
        // Stone or unrelated minerals cannot satisfy a fuel/iron shortage.
        misses = targetItems > 0 ? 0 : Math.min(3, misses + 1);
        retryAt = now + switch (misses) {
            case 0 -> 60_000L;
            case 1 -> 180_000L;
            case 2 -> 360_000L;
            default -> 600_000L;
        };
    }

    boolean tryBay(int stair, int prospects) {
        return active && misses > 0 && targetItems == 0 && prospects < 4 && stair >= 16 && stair % 8 == 0;
    }

    boolean active() { return active; }
    int cuts() { return cuts; }
    int empty() { return empty; }
    int sessionCuts() { return sessionCuts; }
    long remaining(long now) { return Math.max(0, retryAt - now); }

    String describe(long now) {
        return " | Supply runs/cuts: " + trips + "/" + sessionCuts + " | Empty supply runs: " + empty
                + " | Current/last supply cuts: " + cuts + " | Requested supply items collected: " + sessionItems
                + " | Supply miss streak (capped): " + misses + " | Supply retry ms: " + remaining(now);
    }
}
