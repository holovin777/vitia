package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.ObstacleModel.Cause;
import static com.holovin.vitia.runtime.EngineeringPlanner.Strategy;
class EngineeringComposerTest {
    @Test void combinesWaterGapAndReturn(){
        var plans=EngineeringComposer.compose(new ObstacleModel.Assessment(Set.of(Cause.WATER,Cause.UNSUPPORTED_FLOOR,Cause.NO_RETURN)),Set.of(),new EngineeringRanker.Policy(3,5,1,3));
        var repair=plans.stream().filter(p->p.steps().size()==3).findFirst().orElseThrow();
        assertEquals(List.of(Strategy.CONTROL_WATER,Strategy.BRIDGE_GAP,Strategy.VERIFY_RETURN),repair.steps().stream().map(EngineeringPlanner.Candidate::strategy).toList());
        assertTrue(repair.missing().contains("materials.support.ready"));
    }
    @Test void riskCeilingExcludesIncompleteRepairs(){
        var plans=EngineeringComposer.compose(new ObstacleModel.Assessment(Set.of(Cause.WATER,Cause.UNSUPPORTED_FLOOR)),Set.of(),new EngineeringRanker.Policy(2,5,1,3));
        assertEquals(1,plans.size());
        assertEquals(Strategy.DETOUR,plans.getFirst().steps().getFirst().strategy());
    }
    @Test void unknownDoesNotBecomeRepairPlan(){
        assertTrue(EngineeringComposer.compose(new ObstacleModel.Assessment(Set.of(Cause.UNKNOWN)),Set.of(),new EngineeringRanker.Policy(3,5,1,3)).isEmpty());
    }
}
