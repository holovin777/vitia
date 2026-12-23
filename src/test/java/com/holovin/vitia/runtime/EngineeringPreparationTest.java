package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class EngineeringPreparationTest {
    private final EngineeringRanker.Policy policy=new EngineeringRanker.Policy(2,5,1,3);
    private final ObstacleModel.Assessment gap=new ObstacleModel.Assessment(Set.of(ObstacleModel.Cause.UNSUPPORTED_FLOOR));
    private WorldModel world(){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String f:List.of("site.edit.permitted","body.safe_work_stand","support.anchor.verified","storage.support.near"))
            facts.put(f,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        return new WorldModel("vitia",1,facts);
    }
    private SkillLibrary skills(){
        return new SkillLibrary("vitia",List.of(new ActionPlanner.Action("take_support",Set.of("storage.support.near"),Set.of("materials.support.ready"),Set.of(),2)));
    }
    @Test void preparesMaterialsBeforeBridge(){
        var d=EngineeringPreparation.prepare(gap,world(),skills(),101,policy,Set.of("take_support"),Set.of(),100);
        assertEquals(EngineeringPreparation.Status.PREPARE,d.status());
        assertEquals(EngineeringPlanner.Strategy.BRIDGE_GAP,d.strategy().orElseThrow());
        assertEquals("take_support",d.preparation().getFirst().id());
    }
    @Test void cannotInventPermission(){
        assertEquals(EngineeringPreparation.Status.BLOCKED,EngineeringPreparation.prepare(gap,world(),skills(),101,policy,Set.of(),Set.of(),100).status());
    }
    @Test void requestsMissingRouteEvidence(){
        var d=EngineeringPreparation.prepare(gap,world(),skills(),101,policy,Set.of(),Set.of("route.alternative.verified"),100);
        assertEquals(EngineeringPreparation.Status.OBSERVE,d.status());
        assertEquals(Set.of("route.alternative.verified"),d.observe());
    }
}
