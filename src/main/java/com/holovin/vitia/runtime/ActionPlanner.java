package com.holovin.vitia.runtime;

import java.util.*;

/** Pure Java bounded forward planner. Facts are observations, not permissions to act. */
public final class ActionPlanner {
    private ActionPlanner() {}
    public record Action(String id, Set<String> requires, Set<String> adds, Set<String> removes, int cost) {
        public Action {
            if (id == null || id.isBlank() || cost <= 0) throw new IllegalArgumentException("action");
            requires = Set.copyOf(requires); adds = Set.copyOf(adds); removes = Set.copyOf(removes);
            if (!Collections.disjoint(adds, removes)) throw new IllegalArgumentException("conflicting effects");
        }
    }
    public enum Status { SATISFIED, FOUND, UNREACHABLE, BUDGET_EXHAUSTED }
    public record Result(Status status, List<Action> steps) {
        public Result { steps = List.copyOf(steps); }
    }
    private record Node(Set<String> facts, List<Action> steps, long cost, long sequence) {}
    public static Result plan(Set<String> initial, Set<String> goal, List<Action> actions, int budget) {
        if (budget < 1 || budget > 10000) throw new IllegalArgumentException("budget");
        initial = Set.copyOf(initial); goal = Set.copyOf(goal); actions = List.copyOf(actions);
        if (initial.containsAll(goal)) return new Result(Status.SATISFIED, List.of());
        // Backward relevance closure: every useful action must establish a goal
        // or a prerequisite of another useful action. Keep all alternative producers.
        var relevantFacts = new HashSet<>(goal);
        var relevantActions = new HashSet<Action>();
        boolean changedRelevance;
        do {
            changedRelevance = false;
            for (var action : actions) {
                if (!Collections.disjoint(action.adds(), relevantFacts) && relevantActions.add(action)) {
                    changedRelevance |= relevantFacts.addAll(action.requires());
                }
            }
        } while (changedRelevance);
        actions = actions.stream().filter(relevantActions::contains).toList();
        // Delete-relaxed reachability is an upper bound: if even this cannot
        // establish the goal, no executable sequence can establish it.
        var reachable = new HashSet<>(initial);
        boolean grew;
        do {
            grew = false;
            for (var action : actions)
                if (reachable.containsAll(action.requires())) grew |= reachable.addAll(action.adds());
        } while (grew);
        if (!reachable.containsAll(goal)) return new Result(Status.UNREACHABLE, List.of());
        var queue = new PriorityQueue<Node>(Comparator.comparingLong(Node::cost).thenComparingLong(Node::sequence));
        var best = new HashMap<Set<String>, Long>();
        queue.add(new Node(initial, List.of(), 0, 0)); best.put(initial, 0L);
        long sequence = 0;
        int expanded = 0;
        while (!queue.isEmpty()) {
            var n = queue.remove();
            if (n.cost() != best.get(n.facts())) continue;
            if (n.facts().containsAll(goal)) return new Result(Status.FOUND, n.steps());
            if (expanded++ >= budget) return new Result(Status.BUDGET_EXHAUSTED, List.of());
            for (var a : actions) {
                if (!n.facts().containsAll(a.requires())) continue;
                var changed = new HashSet<>(n.facts());
                changed.removeAll(a.removes()); changed.addAll(a.adds());
                var next = Set.copyOf(changed);
                long cost = n.cost() + a.cost();
                if (cost >= best.getOrDefault(next, Long.MAX_VALUE)) continue;
                if (!best.containsKey(next) && best.size() >= budget) return new Result(Status.BUDGET_EXHAUSTED, List.of());
                best.put(next, cost);
                var steps = new ArrayList<>(n.steps()); steps.add(a);
                queue.add(new Node(next, List.copyOf(steps), cost, ++sequence));
            }
        }
        return new Result(Status.UNREACHABLE, List.of());
    }
}
