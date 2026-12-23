package com.holovin.vitia.runtime;
import java.util.*;
import static com.holovin.vitia.runtime.EngineeringPlanner.*;
import static com.holovin.vitia.runtime.ObstacleModel.Cause;

/** Hypothetical complete coverage, not an executable sequence. Replan after every intervention. */
public final class EngineeringComposer {
    private EngineeringComposer(){}
    public record Plan(List<Candidate> steps,Set<String> missing,int effort,int peakRisk){
        public Plan {steps=List.copyOf(steps);missing=Set.copyOf(missing);}
    }
    public static List<Plan> compose(ObstacleModel.Assessment obstacle,Set<String> facts,EngineeringRanker.Policy policy){
        if(obstacle.clear()||obstacle.causes().contains(Cause.UNKNOWN))return List.of();
        var candidates=EngineeringPlanner.propose(obstacle,facts).stream().filter(c->c.risk()<=policy.maxRisk()).toList();
        var plans=new ArrayList<Plan>();
        // Fixed strategy catalog: at most eight candidates.
        for(int mask=1;mask<(1<<candidates.size());mask++){
            var steps=new ArrayList<Candidate>();var covered=EnumSet.noneOf(Cause.class);
            var missing=new TreeSet<String>();int effort=0,risk=0;
            for(int i=0;i<candidates.size();i++)if((mask&(1<<i))!=0){
                var c=candidates.get(i);steps.add(c);covered.addAll(c.addresses());
                missing.addAll(c.missing());effort+=c.effort();risk=Math.max(risk,c.risk());
            }
            if(!covered.containsAll(obstacle.causes()))continue;
            if(steps.size()>1&&steps.stream().anyMatch(c->c.strategy()==Strategy.DETOUR))continue;
            // Drop redundant combinations.
            if(steps.stream().anyMatch(c->{
                var others=EnumSet.noneOf(Cause.class);
                for(var other:steps)if(other!=c)others.addAll(other.addresses());
                return others.containsAll(obstacle.causes());
            }))continue;
            steps.sort(Comparator.comparingInt(c->order(c.strategy())));
            plans.add(new Plan(steps,missing,effort,risk));
        }
        plans.sort(Comparator.comparing((Plan p)->!p.missing().isEmpty())
            .thenComparingLong(p->(long)p.peakRisk()*policy.riskWeight()+(long)p.effort()*policy.effortWeight()+(long)p.missing().size()*policy.missingWeight())
            .thenComparing(p->p.steps().toString()));
        return List.copyOf(plans);
    }
    private static int order(Strategy s){
        return switch(s){
            case CONTROL_WATER -> 0;
            case OPEN_DOOR,CLEAR_BLOCK -> 1;
            case BRIDGE_GAP,BUILD_STEPS -> 2;
            case VERIFY_RETURN -> 3;
            default -> 4;
        };
    }
}
