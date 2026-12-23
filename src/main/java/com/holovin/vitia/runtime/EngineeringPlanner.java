package com.holovin.vitia.runtime;
import java.util.*;
import static com.holovin.vitia.runtime.ObstacleModel.Cause;

/** Hypotheses only. Every intervention requires fresh adapter verification. */
public final class EngineeringPlanner {
    private EngineeringPlanner(){}
    public enum Strategy {OBSERVE,DETOUR,OPEN_DOOR,CLEAR_BLOCK,BRIDGE_GAP,CONTROL_WATER,BUILD_STEPS,VERIFY_RETURN}
    public record Candidate(Strategy strategy,Set<Cause> addresses,Set<String> missing,int effort,int risk){
        public Candidate {addresses=Set.copyOf(addresses);missing=Set.copyOf(missing);}
    }
    private static Candidate candidate(Strategy s,Set<Cause> causes,Set<String> facts,Set<String> required,int effort,int risk){
        var missing=new TreeSet<>(required);missing.removeAll(facts);
        return new Candidate(s,causes,missing,effort,risk);
    }
    public static List<Candidate> propose(ObstacleModel.Assessment assessment,Set<String> facts){
        var causes=assessment.causes();var result=new ArrayList<Candidate>();
        if(causes.isEmpty())return List.of();
        if(causes.contains(Cause.UNKNOWN))
            return List.of(candidate(Strategy.OBSERVE,causes,facts,Set.of(),1,0));
        result.add(candidate(Strategy.DETOUR,causes,facts,Set.of("route.alternative.verified"),2,0));
        // Never propose edits to protected or lava-exposed passages.
        if(causes.contains(Cause.PROTECTED)||causes.contains(Cause.LAVA))return List.copyOf(result);
        var edit=Set.of("site.edit.permitted","body.safe_work_stand");
        if(causes.contains(Cause.CLOSED_DOOR))
            result.add(candidate(Strategy.OPEN_DOOR,Set.of(Cause.CLOSED_DOOR),facts,Set.of("door.interaction.permitted","body.safe_work_stand"),1,1));
        if(causes.contains(Cause.SOLID_BLOCK))
            result.add(candidate(Strategy.CLEAR_BLOCK,Set.of(Cause.SOLID_BLOCK),facts,plus(edit,"block.safe_to_remove","tool.suitable"),3,2));
        if(causes.contains(Cause.UNSUPPORTED_FLOOR))
            result.add(candidate(Strategy.BRIDGE_GAP,Set.of(Cause.UNSUPPORTED_FLOOR),facts,plus(edit,"support.anchor.verified","materials.support.ready"),4,2));
        if(causes.contains(Cause.WATER))
            result.add(candidate(Strategy.CONTROL_WATER,Set.of(Cause.WATER),facts,plus(edit,"water.flow.assessed","materials.support.ready"),5,3));
        if(causes.contains(Cause.STEEP_DROP)||causes.contains(Cause.STEEP_ASCENT)){
            var slopes=EnumSet.copyOf(causes);slopes.retainAll(Set.of(Cause.STEEP_DROP,Cause.STEEP_ASCENT));
            result.add(candidate(Strategy.BUILD_STEPS,slopes,facts,plus(edit,"support.anchor.verified","materials.support.ready"),5,2));
        }
        if(causes.contains(Cause.NO_RETURN))
            result.add(candidate(Strategy.VERIFY_RETURN,Set.of(Cause.NO_RETURN),facts,Set.of("route.return.observed"),1,0));
        return List.copyOf(result);
    }
    private static Set<String> plus(Set<String> base,String... extra){
        var result=new HashSet<>(base);result.addAll(List.of(extra));return result;
    }
}
