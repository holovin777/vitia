package com.holovin.vitia.api;

import java.util.List;
import java.util.Map;

/**
 * Versioned contract for trusted, locally installed policy modules.
 * Called once off the server thread; return data only, not callbacks.
 * Do not use Bukkit, start threads, retain plugin references or perform world edits.
 */
public interface BrainPolicy {
    int API_VERSION = 3;
    int apiVersion();
    Map<String, Double> goalOffsets();

    /** API 2: bounded operational decisions. Missing entries retain core defaults. */
    default Map<String, Integer> operationalParameters() { return Map.of(); }

    /** API 2: complete permutation of optional settlement project identifiers, or empty for defaults. */
    default List<String> projectOrder() { return List.of(); }
    /** API 3: pure decision code compiled into a finite strategy table off-thread.
     * Implementations must be deterministic and side-effect free.
     */
    default BrainPlan plan(BrainSituation situation) {
        return new BrainPlan(goalOffsets(), operationalParameters(), projectOrder());
    }
}
