package com.holovin.vitia.runtime;

import java.util.*;

/** Diagnoses blocked goals without treating hypothetical facts as observations. */
public final class ProblemSolver {
    private ProblemSolver() {}
    public enum Status { READY, SATISFIED, NEED_OBSERVATION, BLOCKED, BUDGET_EXHAUSTED }
    public record Decision(Status status, List<ActionPlanner.Action> steps, Set<String> observe) {
        public Decision { steps=List.copyOf(steps); observe=Set.copyOf(observe); }
    }
    public static Decision solve(WorldModel world, SkillLibrary skills, long now, Set<String> goal,
                                 Set<String> permitted, Set<String> observable, int budget) {
        var actual=skills.plan(world,now,goal,permitted,budget);
        switch(actual.status()) {
            case FOUND: return new Decision(Status.READY,actual.steps(),Set.of());
            case SATISFIED: return new Decision(Status.SATISFIED,List.of(),Set.of());
            case BUDGET_EXHAUSTED: return new Decision(Status.BUDGET_EXHAUSTED,List.of(),Set.of());
            default: break;
        }
        var actions=skills.actions(permitted);
        var unknown=new TreeSet<String>();
        for(var a:actions) for(var fact:a.requires())
            if(observable.contains(fact)&&world.truth(fact,now)==WorldModel.Truth.UNKNOWN) unknown.add(fact);
        for(var fact:goal)
            if(observable.contains(fact)&&world.truth(fact,now)==WorldModel.Truth.UNKNOWN) unknown.add(fact);
        if(unknown.isEmpty()) return new Decision(Status.BLOCKED,List.of(),Set.of());
        var hypothetical=new HashSet<>(world.facts(now));
        hypothetical.addAll(unknown);
        var possible=ActionPlanner.plan(hypothetical,goal,actions,budget);
        if(possible.status()==ActionPlanner.Status.BUDGET_EXHAUSTED)
            return new Decision(Status.BUDGET_EXHAUSTED,List.of(),Set.of());
        if(possible.status()==ActionPlanner.Status.UNREACHABLE)
            return new Decision(Status.BLOCKED,List.of(),Set.of());
        // Identify assumptions actually consumed before a planned action establishes them.
        var established=new HashSet<>(world.facts(now));
        var needed=new TreeSet<String>();
        for(var a:possible.steps()) {
            for(var fact:a.requires()) if(!established.contains(fact)&&unknown.contains(fact)) {
                needed.add(fact); established.add(fact);
            }
            established.removeAll(a.removes()); established.addAll(a.adds());
        }
        for(var fact:goal) if(!established.contains(fact)&&unknown.contains(fact)) needed.add(fact);
        return new Decision(needed.isEmpty()?Status.BLOCKED:Status.NEED_OBSERVATION,List.of(),needed);
    }
}
