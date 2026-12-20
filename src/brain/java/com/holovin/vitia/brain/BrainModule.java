package com.holovin.vitia.brain;

import com.holovin.vitia.api.BrainPolicy;
import java.util.Map;

/** Example independently built policy; slightly favors useful estate and mining work. */
public final class BrainModule implements BrainPolicy {
    @Override public int apiVersion() { return API_VERSION; }
    @Override public Map<String, Double> goalOffsets() {
        return Map.of("MINE", 2.0, "ESTATE", 3.0);
    }
}
