package com.holovin.vitia.runtime;
import java.util.*;

/** Selects a next hypothesis, never certifies passage or authorizes edits. */
public final class EngineeringRanker {
    private EngineeringRanker(){}
    public enum Status {CLEAR,READY_TO_VERIFY,NEED_PREREQUISITES,NO_ACCEPTABLE_OPTION}
    public record Policy(int maxRisk,int riskWeight,int effortWeight,int missingWeight){
        public Policy {if(maxRisk<0||maxRisk>10||riskWeight<1||riskWeight>100||effortWeight<1||effortWeight>100||missingWeight<1||missingWeight>100)throw new IllegalArgumentException("policy");}
    }
    public record Ranked(EngineeringPlanner.Candidate candidate,long score,boolean fullCoverage){}
    public record Decision(Status status,List<Ranked> alternatives){
        public Decision {alternatives=List.copyOf(alternatives);}
    }
    public static Decision choose(ObstacleModel.Assessment obstacle,Set<String> facts,Policy policy){
        if(obstacle.clear())return new Decision(Status.CLEAR,List.of());
        var ranked=new ArrayList<Ranked>();
        for(var c:EngineeringPlanner.propose(obstacle,facts)){
            if(c.risk()>policy.maxRisk())continue;
            boolean full=c.addresses().containsAll(obstacle.causes());
            long score=(long)c.risk()*policy.riskWeight()+(long)c.effort()*policy.effortWeight()
                +(long)c.missing().size()*policy.missingWeight();
            ranked.add(new Ranked(c,score,full));
        }
        ranked.sort(Comparator.comparing((Ranked r)->!r.candidate().missing().isEmpty())
            .thenComparing(r->!r.fullCoverage()).thenComparingLong(Ranked::score)
            .thenComparing(r->r.candidate().strategy().name()));
        if(ranked.isEmpty())return new Decision(Status.NO_ACCEPTABLE_OPTION,List.of());
        return new Decision(ranked.getFirst().candidate().missing().isEmpty()?Status.READY_TO_VERIFY:Status.NEED_PREREQUISITES,ranked);
    }
}
