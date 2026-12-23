package com.holovin.vitia.runtime;
import java.util.*;

/** Prepare only the first intervention; re-observe and replan after each change. */
public final class EngineeringPreparation {
    private EngineeringPreparation(){}
    public enum Status {CLEAR,OBSERVE,PREPARE,VERIFY_INTERVENTION,BLOCKED,BUDGET_EXHAUSTED}
    public record Decision(Status status,Optional<EngineeringPlanner.Strategy> strategy,
                           List<ActionPlanner.Action> preparation,Set<String> observe){
        public Decision {preparation=List.copyOf(preparation);observe=Set.copyOf(observe);}
    }
    public static Decision prepare(ObstacleModel.Assessment obstacle,WorldModel world,SkillLibrary skills,long now,
                                   EngineeringRanker.Policy policy,Set<String> permitted,Set<String> observable,int budget){
        if(budget<1||budget>10000)throw new IllegalArgumentException("budget");
        if(obstacle.clear())return empty(Status.CLEAR);
        if(obstacle.causes().contains(ObstacleModel.Cause.UNKNOWN))
            return new Decision(Status.OBSERVE,Optional.of(EngineeringPlanner.Strategy.OBSERVE),List.of(),Set.of());
        Decision observation=null;
        var attempted=EnumSet.noneOf(EngineeringPlanner.Strategy.class);
        for(var plan:EngineeringComposer.compose(obstacle,world.facts(now),policy)){
            var first=plan.steps().getFirst();
            if(!attempted.add(first.strategy()))continue;
            var strategy=Optional.of(first.strategy());
            var d=ProblemSolver.solve(world,skills,now,first.missing(),permitted,observable,budget);
            switch(d.status()){
                case SATISFIED: return new Decision(Status.VERIFY_INTERVENTION,strategy,List.of(),Set.of());
                case READY: return new Decision(Status.PREPARE,strategy,d.steps(),Set.of());
                case NEED_OBSERVATION: if(observation==null)observation=new Decision(Status.OBSERVE,strategy,List.of(),d.observe());break;
                case BUDGET_EXHAUSTED: return empty(Status.BUDGET_EXHAUSTED);
                case BLOCKED: break;
            }
        }
        return observation==null?empty(Status.BLOCKED):observation;
    }
    private static Decision empty(Status status){return new Decision(status,Optional.empty(),List.of(),Set.of());}
}
