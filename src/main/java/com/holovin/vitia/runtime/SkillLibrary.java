package com.holovin.vitia.runtime;

import java.util.*;

/** Per-character skill evidence. Predictions never grant physical permissions. */
public final class SkillLibrary {
    public enum Outcome { VERIFIED_SUCCESS, VERIFIED_FAILURE, UNAVAILABLE }
    public record Evidence(long successes, long failures, long unavailable) {
        public Evidence {
            if (successes < 0 || failures < 0 || unavailable < 0) throw new IllegalArgumentException("counts");
        }
        public double reliability() { return (successes + 2.0) / (successes + (double) failures + 4.0); }
        Evidence record(Outcome outcome) {
            return switch (outcome) {
                case VERIFIED_SUCCESS -> new Evidence(Math.incrementExact(successes), failures, unavailable);
                case VERIFIED_FAILURE -> new Evidence(successes, Math.incrementExact(failures), unavailable);
                case UNAVAILABLE -> new Evidence(successes, failures, Math.incrementExact(unavailable));
            };
        }
    }
    private final String character;
    private final Map<String, ActionPlanner.Action> catalog;
    private final Map<String, Evidence> evidence;
    public SkillLibrary(String character, List<ActionPlanner.Action> actions) {
        this(character, index(actions), Map.of());
    }
    private SkillLibrary(String character, Map<String, ActionPlanner.Action> catalog, Map<String, Evidence> evidence) {
        if (character == null || character.isBlank()) throw new IllegalArgumentException("character");
        this.character = character; this.catalog = Map.copyOf(catalog); this.evidence = Map.copyOf(evidence);
    }
    private static Map<String, ActionPlanner.Action> index(List<ActionPlanner.Action> actions) {
        var map = new HashMap<String, ActionPlanner.Action>();
        for (var a : actions) if (map.putIfAbsent(a.id(), a) != null) throw new IllegalArgumentException("duplicate skill");
        return map;
    }
    public String character() { return character; }
    public Evidence evidence(String id) {
        if (!catalog.containsKey(id)) throw new IllegalArgumentException("unknown skill");
        return evidence.getOrDefault(id, new Evidence(0,0,0));
    }
    public SkillLibrary record(String id, Outcome outcome) {
        var next = new HashMap<>(evidence);
        next.put(id, evidence(id).record(Objects.requireNonNull(outcome)));
        return new SkillLibrary(character, catalog, next);
    }
    public List<ActionPlanner.Action> actions(Set<String> permitted) {
        return catalog.values().stream().filter(a -> permitted.contains(a.id()))
            .sorted(Comparator.comparing(ActionPlanner.Action::id))
            .map(a -> new ActionPlanner.Action(a.id(), a.requires(), a.adds(), a.removes(),
                (int)Math.min(Integer.MAX_VALUE, Math.ceil(a.cost() * (2.0 - evidence(a.id()).reliability())))))
            .toList();
    }
    public ActionPlanner.Result plan(WorldModel world, long now, Set<String> goal, Set<String> permitted, int budget) {
        if (!character.equals(world.character())) throw new IllegalArgumentException("character mismatch");
        return world.plan(now, goal, actions(permitted), budget);
    }
}
