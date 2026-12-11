package com.holovin.vitia;

/** Track a high-water mark per directed leg, not the most recent movement. */
final class MineProgress {
    private int best, lastEdits;
    private boolean decreasing;
    private long lastProgress;

    void reset() { lastProgress = 0; }
    void pause(long now) { lastProgress = now; }

    long stalledFor(long now, int depth, int edits, boolean backtracking) {
        if (lastProgress == 0 || decreasing != backtracking || edits != lastEdits
                || (backtracking ? depth < best : depth > best)) {
            best = depth;
            lastEdits = edits;
            decreasing = backtracking;
            lastProgress = now;
        }
        return now - lastProgress;
    }

    static boolean backtracking(boolean exiting, boolean leavingBranch, boolean leavingSupplyBranch,
                                int stair, int targetStair) {
        return exiting || leavingBranch || leavingSupplyBranch || (targetStair > 0 && stair > targetStair);
    }
}
