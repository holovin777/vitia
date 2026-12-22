package com.holovin.vitia.runtime;

import java.util.*;

/** Immutable observations for one character. Unknown and stale facts never authorize actions. */
public record WorldModel(String character, long revision, Map<String, Observation> observations) {
    public enum Truth { PRESENT, ABSENT, UNKNOWN }
    public record Observation(Truth truth, long observedAt, long validForMillis) {
        public Observation {
            Objects.requireNonNull(truth);
            if (observedAt < 0 || validForMillis <= 0) throw new IllegalArgumentException("observation time");
        }
        public Truth at(long now) {
            return now >= observedAt && now - observedAt < validForMillis ? truth : Truth.UNKNOWN;
        }
    }
    public WorldModel {
        if (character == null || character.isBlank() || revision < 0) throw new IllegalArgumentException("identity");
        observations = Map.copyOf(observations);
    }
    public static WorldModel empty(String character) { return new WorldModel(character, 0, Map.of()); }
    public WorldModel update(long nextRevision, Map<String, Observation> changes) {
        if (nextRevision <= revision) throw new IllegalArgumentException("stale revision");
        var merged = new HashMap<>(observations);
        changes.forEach((key, value) -> {
            Objects.requireNonNull(key); Objects.requireNonNull(value);
            var previous = merged.get(key);
            if (previous != null && previous.observedAt() > value.observedAt())
                throw new IllegalArgumentException("stale observation");
            merged.put(key, value);
        });
        return new WorldModel(character, nextRevision, merged);
    }
    public Truth truth(String fact, long now) {
        var value = observations.get(fact);
        return value == null ? Truth.UNKNOWN : value.at(now);
    }
    public Set<String> facts(long now) {
        var result = new HashSet<String>();
        observations.forEach((key, value) -> { if (value.at(now) == Truth.PRESENT) result.add(key); });
        return Set.copyOf(result);
    }
    public ActionPlanner.Result plan(long now, Set<String> goal, List<ActionPlanner.Action> actions, int budget) {
        return ActionPlanner.plan(facts(now), goal, actions, budget);
    }
}
