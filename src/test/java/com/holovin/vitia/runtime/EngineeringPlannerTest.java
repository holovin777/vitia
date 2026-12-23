package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.ObstacleModel.Cause;
class EngineeringPlannerTest {
    @Test void proposesBridgeAndWaterControlSeparately(){
        var candidates=EngineeringPlanner.propose(new ObstacleModel.Assessment(Set.of(Cause.WATER,Cause.UNSUPPORTED_FLOOR)),Set.of());
        assertEquals(3,candidates.size());
        var bridge=candidates.stream().filter(c->c.strategy()==EngineeringPlanner.Strategy.BRIDGE_GAP).findFirst().orElseThrow();
        assertTrue(bridge.missing().contains("materials.support.ready"));
        assertEquals(Set.of(Cause.UNSUPPORTED_FLOOR),bridge.addresses());
    }
    @Test void protectedSiteOnlyAllowsDetourHypothesis(){
        var candidates=EngineeringPlanner.propose(new ObstacleModel.Assessment(Set.of(Cause.PROTECTED,Cause.SOLID_BLOCK)),Set.of());
        assertEquals(1,candidates.size());
        assertEquals(EngineeringPlanner.Strategy.DETOUR,candidates.getFirst().strategy());
    }
    @Test void unknownRequiresObservation(){
        assertEquals(EngineeringPlanner.Strategy.OBSERVE,EngineeringPlanner.propose(new ObstacleModel.Assessment(Set.of(Cause.UNKNOWN)),Set.of()).getFirst().strategy());
    }
}
