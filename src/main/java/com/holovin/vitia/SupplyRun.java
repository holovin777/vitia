package com.holovin.vitia;

/** Session counters and the retry policy shared by all supply exit paths. */
final class SupplyRun {
    private boolean active;
    private int trips, cuts, sessionCuts, empty, misses, targetItems, sessionItems;
    private long retryAt;
    private int branchBaseline, barrenBranches, sessionBarren, sideSteps;
    private boolean sideStep, triedSideStep;

    void start() {
        if (active) throw new IllegalStateException("Supply trip already active");
        trips++;
        active = true;
        cuts = targetItems = barrenBranches = 0;
        beginBranch();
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

    void beginBranch() {
        branchBaseline = targetItems;
        sideStep = triedSideStep = false;
    }

    void reachedSideStand() {
        sideStep = triedSideStep = true;
        sideSteps++;
    }

    boolean canApproach() { return active && !triedSideStep; }
    void backOnRoute() { sideStep = false; }
    boolean onSideStand() { return sideStep; }

    // Only completed inspections count. A safety exit must never mark an
    // unvisited branch as depleted. Credit gains on this branch alone.
    long branchDelay(boolean inspected) {
        if (!inspected || targetItems > branchBaseline) return 600_000L;
        barrenBranches++;
        sessionBarren++;
        return 3_600_000L;
    }

    boolean seekAnotherBranch() {
        return barrenBranches < (misses == 0 ? 2 : 1);
    }

    // The first miss unlocks prospecting. Give it a chance before resting
    // an unchanged shaft with no other eligible passages.
    boolean exhaustedShaft(int prospects) {
        return active && misses > 0 && cuts == 0 && prospects == 0;
    }

    boolean tryBay(int stair, int prospects) {
        return active && misses > 0 && targetItems == 0 && prospects < 4 && stair >= 12 && stair % 4 == 0;
    }

    boolean active() { return active; }
    int cuts() { return cuts; }
    int targetItems() { return targetItems; }
    int missStreak() { return misses; }
    int empty() { return empty; }
    int sessionCuts() { return sessionCuts; }
    long remaining(long now) { return Math.max(0, retryAt - now); }

    String describe(long now) {
        return " | Supply runs/cuts: " + trips + "/" + sessionCuts + " | Empty supply runs: " + empty
                + " | Current/last supply cuts: " + cuts + " | Requested supply items collected: " + sessionItems
                + " | Supply branches without requested items: " + sessionBarren
                + " | Supply ore approach steps: " + sideSteps
                + " | Supply miss streak (capped): " + misses + " | Supply retry ms: " + remaining(now);
    }
}
