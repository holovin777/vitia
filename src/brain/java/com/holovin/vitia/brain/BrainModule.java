package com.holovin.vitia.brain;

import com.holovin.vitia.api.BrainPolicy;
import java.util.List;
import java.util.Map;

/** Independently replaceable settlement, expedition and pursuit policy. */
public final class BrainModule implements BrainPolicy {
    @Override public int apiVersion() { return API_VERSION; }
    @Override public Map<String, Double> goalOffsets() {
        return Map.of("MINE", 4.0, "ESTATE", 3.0, "PEN", 2.0);
    }
    @Override public Map<String, Integer> operationalParameters() {
        return Map.of("COAST_RESERVE", 45, "RAIL_RESERVE", 40,
                "DEEP_MINE_RESERVE", 60, "MINE_SUPPLY_RETRY_TICKS", 20,
                "PURSUIT_HEALTH", 16, "PURSUIT_FOOD", 13);
    }
    @Override public List<String> projectOrder() {
        return List.of("MINE_ACCESS", "GARDEN", "PEN", "UPPER_FLOOR", "TREE_CLEANUP", "HOMESTEAD");
    }
}
