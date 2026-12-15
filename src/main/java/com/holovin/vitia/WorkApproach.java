package com.holovin.vitia;

/** Bounded work approach, based on actual progress towards a stable target.
 * Changing cells, alternating goals and cooldown waits do not renew a lease. */
final class WorkApproach {
    private String target;
    private long started, improved;
    private double best;
    boolean allowed(String key, double distanceSquared, long now) {
        if (!key.equals(target)) {
            target=key;started=improved=now;best=distanceSquared;
        } else if (distanceSquared < best-.20) {
            best=distanceSquared;improved=now;
        }
        return now-started<30000 && now-improved<8000;
    }
    void reset(){target=null;}
}
