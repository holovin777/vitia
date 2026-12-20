package com.holovin.vitia;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable, validated policy data; no provider code runs on the tick thread. */
final class BrainDecisions {
    enum Parameter {
        COAST_RESERVE(30, 30, 85),
        RAIL_RESERVE(30, 30, 85),
        DEEP_MINE_RESERVE(55, 55, 85),
        MINE_SUPPLY_RETRY_TICKS(10, 10, 120),
        PURSUIT_HEALTH(0, 0, 20),
        PURSUIT_FOOD(0, 0, 20),
        LOCAL_PROJECT_RESERVE(15, 15, 60),
        COMPLETION_RESERVE(30, 30, 75),
        PROJECT_STALL_SECONDS(45, 30, 60),
        PROJECT_SHIFT_SECONDS(90, 60, 120),
        EQUIPMENT_RETRY_TICKS(100, 40, 240),
        WAREHOUSE_RETRY_TICKS(100, 40, 240),
        RENEWAL_RETRY_TICKS(120, 40, 240),
        LOCAL_RETRY_MILLIS(2000, 1000, 10000),
        STANDBY_RETRY_MILLIS(1000, 1000, 5000);
        final int fallback, min, max;
        Parameter(int fallback, int min, int max) {
            this.fallback = fallback; this.min = min; this.max = max;
        }
    }

    // IDs match the existing completion-project handlers. A permutation cannot
    // remove work, and core cooldowns/commitments always remain authoritative.
    private static final List<String> PROJECTS = List.of(
            "GARDEN", "UPPER_FLOOR", "MINE_ACCESS", "PEN", "TREE_CLEANUP", "HOMESTEAD");
    static final BrainDecisions DEFAULT = new BrainDecisions(Map.of(), List.of());
    private final Map<Parameter, Integer> parameters;
    private final List<Integer> order;

    BrainDecisions(Map<String, Integer> raw, List<String> projects) {
        if (raw == null || raw.size() > Parameter.values().length || projects == null
                || (!projects.isEmpty() && projects.size() != PROJECTS.size()))
            throw new IllegalArgumentException("Invalid operational policy");
        EnumMap<Parameter, Integer> validated = new EnumMap<>(Parameter.class);
        for (Parameter p : Parameter.values()) validated.put(p, p.fallback);
        for (var entry : raw.entrySet()) {
            Parameter p = Parameter.valueOf(entry.getKey());
            Integer value = entry.getValue();
            if (value == null || value < p.min || value > p.max)
                throw new IllegalArgumentException("Invalid operational parameter " + p);
            validated.put(p, value);
        }
        parameters = Map.copyOf(validated);
        List<String> names = projects.isEmpty() ? PROJECTS : List.copyOf(projects);
        if (names.size() != PROJECTS.size() || !Set.copyOf(names).equals(Set.copyOf(PROJECTS)))
            throw new IllegalArgumentException("Invalid project permutation");
        order = names.stream().map(PROJECTS::indexOf).toList();
    }

    int value(Parameter p) { return parameters.get(p); }

    boolean allowPursuit(double health, double food) {
        return health >= value(Parameter.PURSUIT_HEALTH) && food >= value(Parameter.PURSUIT_FOOD);
    }

    int projectAfter(int last, int offset) {
        int position = order.indexOf(last);
        return order.get(Math.floorMod(position + 1 + offset, order.size()));
    }

    String describe() {
        return "Brain operations: coast=" + value(Parameter.COAST_RESERVE)
                + ", rail=" + value(Parameter.RAIL_RESERVE) + ", deepMine=" + value(Parameter.DEEP_MINE_RESERVE)
                + ", mineRetry=" + value(Parameter.MINE_SUPPLY_RETRY_TICKS)
                + ", pursuit=" + value(Parameter.PURSUIT_HEALTH) + "/" + value(Parameter.PURSUIT_FOOD)
                + " | Brain local work: reserve=" + value(Parameter.LOCAL_PROJECT_RESERVE)
                + ", completion=" + value(Parameter.COMPLETION_RESERVE)
                + ", shift=" + value(Parameter.PROJECT_SHIFT_SECONDS) + "s"
                + ", equipmentRetry=" + value(Parameter.EQUIPMENT_RETRY_TICKS)
                + ", warehouseRetry=" + value(Parameter.WAREHOUSE_RETRY_TICKS)
                + ", renewalRetry=" + value(Parameter.RENEWAL_RETRY_TICKS)
                + " | Brain project order: " + order.stream().map(PROJECTS::get).toList();
    }
}
