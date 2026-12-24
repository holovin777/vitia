package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PrerequisiteDiagnosticsTest {
    private ActionPlanner.Action action(String id,String requires,String adds){
        return new ActionPlanner.Action(id,Set.of(requires),Set.of(adds),Set.of(),1);
    }
    @Test void explainsTransitiveMissingFactsWithoutChangingWorld(){
        var world=WorldModel.empty("vitia");
        var gaps=PrerequisiteDiagnostics.explain(world,1,Set.of("pick"),List.of(action("craft","iron","pick"),action("take","chest","iron")));
        assertEquals(List.of(new PrerequisiteDiagnostics.Gap("craft",Set.of("iron")),new PrerequisiteDiagnostics.Gap("take",Set.of("chest"))),gaps);
        assertTrue(world.facts(1).isEmpty());
    }
    @Test void terminatesOnCyclesAndIgnoresUnrelatedSkills(){
        var gaps=PrerequisiteDiagnostics.explain(WorldModel.empty("vitia"),1,Set.of("a"),List.of(action("one","b","a"),action("two","a","b"),action("other","wood","house")));
        assertEquals(2,gaps.size());
    }
    @Test void excludesFreshObservedPrerequisites(){
        var world=WorldModel.empty("vitia").update(1,Map.of("iron",new WorldModel.Observation(WorldModel.Truth.PRESENT,0,10)));
        assertTrue(PrerequisiteDiagnostics.explain(world,1,Set.of("pick"),List.of(action("craft","iron","pick"))).isEmpty());
        assertEquals(1,PrerequisiteDiagnostics.explain(world,10,Set.of("pick"),List.of(action("craft","iron","pick"))).size());
    }
}
