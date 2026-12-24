package com.holovin.vitia.runtime;

import java.util.*;

/** Selects achievable intermediate outcomes without changing the parent intent or world. */
public final class AutonomousSubgoals {
    private AutonomousSubgoals() {}
    public record Candidate(String fact, List<String> steps) {
        public Candidate { steps=List.copyOf(steps); }
    }
    public static List<Candidate> find(WorldModel world,long now,Set<String> parent,
            List<ActionPlanner.Action> catalog,Set<String> permitted) {
        var skills=new SkillLibrary(world.character(),catalog);
        var facts=new TreeSet<String>();
        for(var gap:PrerequisiteDiagnostics.explain(world,now,parent,catalog))facts.addAll(gap.missing());
        facts.removeAll(parent);
        var candidates=new ArrayList<Candidate>();
        for(String fact:facts) {
            var plan=ProblemSolver.solve(world,skills,now,Set.of(fact),permitted,Set.of(),128);
            if(plan.status()==ProblemSolver.Status.READY)
                candidates.add(new Candidate(fact,plan.steps().stream().map(ActionPlanner.Action::id).toList()));
        }
        candidates.sort(Comparator.comparingInt((Candidate c)->c.steps().size()).thenComparing(Candidate::fact));
        return List.copyOf(candidates);
    }
}
