package com.holovin.vitia.runtime;

import java.util.*;

/** Selects achievable intermediate outcomes without changing the parent intent or world. */
public final class AutonomousSubgoals {
    private AutonomousSubgoals() {}
    public record Candidate(String fact, List<String> steps) {
        public Candidate { steps=List.copyOf(steps); }
    }
    /** Only dispatch a supported first step; the parent is replanned from fresh observations. */
    public static Optional<ShadowRuntime.Assessment> executable(List<Candidate> candidates,Set<String> permitted) {
        return candidates.stream().filter(c->!c.steps().isEmpty())
            .filter(c->permitted.contains(c.steps().getFirst()))
            .filter(c->Set.of(InventorySkills.CRAFT_BREAD,InventorySkills.PORTABLE_BREAD,InventorySkills.STOW).contains(c.steps().getFirst()))
            .findFirst().map(c->new ShadowRuntime.Assessment("INTENT_READY",Set.of(c.fact()),c.steps(),Set.of()));
    }
    private static final Set<String> PHYSICAL=Set.of(InventorySkills.CRAFT_BREAD,InventorySkills.PORTABLE_BREAD,InventorySkills.STOW);
    /** Search alternate first steps when the cheapest symbolic plan cannot be dispatched. */
    static List<Candidate> alternatives(WorldModel world,long now,String fact,
            List<ActionPlanner.Action> actions) {
        var initial=world.facts(now);
        var result=new ArrayList<Candidate>();
        if(initial.contains(fact))return List.of();
        for(var first:actions) {
            if(!PHYSICAL.contains(first.id())||!initial.containsAll(first.requires()))continue;
            var next=new HashSet<>(initial);
            next.removeAll(first.removes());next.addAll(first.adds());
            if(next.equals(initial))continue;
            var tail=ActionPlanner.plan(next,Set.of(fact),actions,128);
            if(tail.status()!=ActionPlanner.Status.FOUND&&tail.status()!=ActionPlanner.Status.SATISFIED)continue;
            var steps=new ArrayList<String>();steps.add(first.id());
            tail.steps().forEach(a->steps.add(a.id()));
            result.add(new Candidate(fact,steps));
        }
        return List.copyOf(result);
    }
    public static List<Candidate> find(WorldModel world,long now,Set<String> parent,
            List<ActionPlanner.Action> catalog,Set<String> permitted) {
        return find(world,now,parent,catalog,permitted,new SkillLibrary(world.character(),catalog));
    }
    public static List<Candidate> find(WorldModel world,long now,Set<String> parent,
            List<ActionPlanner.Action> catalog,Set<String> permitted,SkillLibrary skills) {
        if(!world.character().equals(skills.character()))throw new IllegalArgumentException("character mismatch");
        var facts=new TreeSet<String>();
        for(var gap:PrerequisiteDiagnostics.explain(world,now,parent,catalog))facts.addAll(gap.missing());
        facts.removeAll(parent);
        var candidates=new ArrayList<Candidate>();
        for(String fact:facts) {
            var plan=ProblemSolver.solve(world,skills,now,Set.of(fact),permitted,Set.of(),128);
            if(plan.status()==ProblemSolver.Status.READY)
                candidates.add(new Candidate(fact,plan.steps().stream().map(ActionPlanner.Action::id).toList()));
        }
        var permittedActions=skills.actions(permitted);
        for(String fact:facts)for(var candidate:alternatives(world,now,fact,permittedActions))
            if(!candidates.contains(candidate))candidates.add(candidate);
        candidates.sort(Comparator.comparingDouble((Candidate c)->c.steps().size()+c.steps().stream().mapToDouble(id->1.0-skills.evidence(id).reliability()+Math.min(3,skills.evidence(id).unavailable())*0.25).sum()).thenComparing(Candidate::fact).thenComparing(c->String.join(" ",c.steps())));
        return List.copyOf(candidates);
    }
}
