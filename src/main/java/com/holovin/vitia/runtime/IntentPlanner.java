package com.holovin.vitia.runtime;
import java.util.*;

/** Intent-to-outcome mapping. Only measured facts may satisfy an outcome. */
public final class IntentPlanner {
    private IntentPlanner(){}
    public static Set<String> goal(IntelligenceIntent.Goal intent){
        return Set.of(switch(intent){
            case EAT -> "body.food.ready";
            case GATHER -> "work.timber.gained";
            case MAINTAIN -> "work.maintenance.completed";
            case EXPLORE -> "work.frontier.arrived";
            case MINE -> "work.mining.gained";
            case BUILD -> "work.build.completed";
            case STORE -> "work.storage.transferred";
            case CRAFT -> "work.crafting.completed";
        });
    }
    public static ProblemSolver.Decision plan(IntelligenceIntent intent,WorldModel world,SkillLibrary skills,long now,Set<String> permitted,Set<String> observable,int budget){
        if(!intent.fresh(now))return new ProblemSolver.Decision(ProblemSolver.Status.BLOCKED,List.of(),Set.of());
        return ProblemSolver.solve(world,skills,now,goal(intent.goal()),permitted,observable,budget);
    }
}
