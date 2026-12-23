package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.ObstacleModel.Cause;
class EngineeringRankerTest {
    private final EngineeringRanker.Policy policy=new EngineeringRanker.Policy(2,5,1,3);
    @Test void verifiedDetourBeatsPartialRepair(){
        var d=EngineeringRanker.choose(new ObstacleModel.Assessment(Set.of(Cause.WATER,Cause.CLOSED_DOOR)),Set.of("route.alternative.verified","door.interaction.permitted","body.safe_work_stand"),policy);
        assertEquals(EngineeringRanker.Status.READY_TO_VERIFY,d.status());
        assertEquals(EngineeringPlanner.Strategy.DETOUR,d.alternatives().getFirst().candidate().strategy());
        assertTrue(d.alternatives().stream().noneMatch(r->r.candidate().strategy()==EngineeringPlanner.Strategy.CONTROL_WATER));
    }
    @Test void readyDoorBeatsUnverifiedDetour(){
        var d=EngineeringRanker.choose(new ObstacleModel.Assessment(Set.of(Cause.CLOSED_DOOR)),Set.of("door.interaction.permitted","body.safe_work_stand"),policy);
        assertEquals(EngineeringPlanner.Strategy.OPEN_DOOR,d.alternatives().getFirst().candidate().strategy());
    }
    @Test void missingPrerequisitesRemainExplicit(){
        var d=EngineeringRanker.choose(new ObstacleModel.Assessment(Set.of(Cause.PROTECTED)),Set.of(),policy);
        assertEquals(EngineeringRanker.Status.NEED_PREREQUISITES,d.status());
        assertEquals(Set.of("route.alternative.verified"),d.alternatives().getFirst().candidate().missing());
    }
}
