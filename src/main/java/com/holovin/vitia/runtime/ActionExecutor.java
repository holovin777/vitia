package com.holovin.vitia.runtime;

import java.util.*;

/** Single-thread-owned execution state. The bridge must independently validate and deduplicate commands. */
public final class ActionExecutor {
    public enum Status { READY, WAITING, COMPLETE, REPLAN }
    public record Command(UUID id, String character, long revision, String skill, long deadline) {}
    public record Receipt(UUID id, String character, SkillLibrary.Outcome outcome) {}
    private final String character;
    private final Set<String> goal;
    private final ArrayDeque<ActionPlanner.Action> remaining;
    private Command pending;
    private boolean invalid;
    public ActionExecutor(String character, Set<String> goal, ProblemSolver.Decision decision) {
        if(character==null||character.isBlank()||decision.status()!=ProblemSolver.Status.READY||decision.steps().isEmpty())
            throw new IllegalArgumentException("executable plan required");
        this.character=character; this.goal=Set.copyOf(goal); remaining=new ArrayDeque<>(decision.steps());
    }
    private void check(WorldModel world) {
        if(!character.equals(world.character())) throw new IllegalArgumentException("character mismatch");
    }
    public Status status(WorldModel world,long now) {
        check(world);
        if(invalid) return Status.REPLAN;
        if(pending!=null) {
            if(now>=pending.deadline()) { invalid=true; return Status.REPLAN; }
            return Status.WAITING;
        }
        if(world.facts(now).containsAll(goal)) return Status.COMPLETE;
        return remaining.isEmpty()?Status.REPLAN:Status.READY;
    }
    public Optional<Command> next(WorldModel world,long now,Set<String> permitted,long timeout) {
        if(timeout<=0||timeout>300000) throw new IllegalArgumentException("timeout");
        if(status(world,now)!=Status.READY) return Optional.empty();
        var action=remaining.peek();
        if(!permitted.contains(action.id())||!world.facts(now).containsAll(action.requires())) {
            invalid=true; return Optional.empty();
        }
        pending=new Command(UUID.randomUUID(),character,world.revision(),action.id(),Math.addExact(now,timeout));
        return Optional.of(pending);
    }
    /** Accept only matching, timely receipts; success also requires fresh measured effects. */
    public Optional<SkillLibrary.Outcome> accept(Receipt receipt,WorldModel world,long now) {
        check(world);
        if(invalid||pending==null||!pending.id().equals(receipt.id())||!character.equals(receipt.character()))
            return Optional.empty();
        if(now>=pending.deadline()) { invalid=true; return Optional.empty(); }
        var outcome=Objects.requireNonNull(receipt.outcome());
        var action=remaining.peek();
        if(outcome==SkillLibrary.Outcome.VERIFIED_SUCCESS) {
            if(world.revision()<=pending.revision()) return Optional.empty();
            for(var fact:action.adds()) if(world.truth(fact,now)!=WorldModel.Truth.PRESENT) return Optional.empty();
            for(var fact:action.removes()) if(world.truth(fact,now)!=WorldModel.Truth.ABSENT) return Optional.empty();
            remaining.remove();
        } else invalid=true;
        pending=null;
        return Optional.of(outcome);
    }
}
