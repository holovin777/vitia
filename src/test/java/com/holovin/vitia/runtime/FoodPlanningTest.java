package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class FoodPlanningTest {
    private ProblemSolver.Decision plan(WorldModel.Truth table){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("inventory.wheat3","inventory.bread_room"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        facts.put("inventory.bread",new WorldModel.Observation(WorldModel.Truth.ABSENT,100,3000));
        facts.put("workbench.portable_site",new WorldModel.Observation(WorldModel.Truth.ABSENT,100,3000));
        facts.put("workbench.access",new WorldModel.Observation(table,100,3000));
        return ProblemSolver.solve(new WorldModel("vitia",1,facts),
            new SkillLibrary("vitia",InventorySkills.catalog()),101,Set.of("inventory.bread"),
            InventorySkills.shadowSkills(),InventorySkills.observable(),128);
    }
    @Test void plansBreadWithVerifiedIngredientsAndTable(){
        var d=plan(WorldModel.Truth.PRESENT);
        assertEquals(ProblemSolver.Status.READY,d.status());
        assertEquals(List.of(InventorySkills.CRAFT_BREAD),d.steps().stream().map(ActionPlanner.Action::id).toList());
    }
    @Test void requestsObservationRatherThanAssumingTable(){
        var d=plan(WorldModel.Truth.UNKNOWN);
        assertEquals(ProblemSolver.Status.NEED_OBSERVATION,d.status());
        assertEquals(Set.of("workbench.access"),d.observe());
    }
    @Test void doesNotCraftWithoutTable(){
        assertEquals(ProblemSolver.Status.BLOCKED,plan(WorldModel.Truth.ABSENT).status());
    }
}
