package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class InventorySkillsTest {
    @Test void requiresVerifiedWorkbench(){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("inventory.iron3","inventory.stick2","inventory.pick_room"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        // Verify that the pickaxe is absent; otherwise observing the inventory is a valid first step.
        facts.put("inventory.iron_pickaxe",new WorldModel.Observation(WorldModel.Truth.ABSENT,100,3000));
        var world=new WorldModel("vitia",1,facts);
        var skills=new SkillLibrary("vitia",InventorySkills.catalog());
        var allowed=Set.of(InventorySkills.CRAFT_PICK);
        var goal=Set.of("inventory.iron_pickaxe");
        var d=ProblemSolver.solve(world,skills,101,goal,allowed,InventorySkills.observable(),128);
        assertEquals(ProblemSolver.Status.NEED_OBSERVATION,d.status());
        assertEquals(Set.of("workbench.access"),d.observe());
        world=world.update(2,Map.of("workbench.access",new WorldModel.Observation(WorldModel.Truth.PRESENT,102,3000)));
        assertEquals(ProblemSolver.Status.READY,ProblemSolver.solve(world,skills,103,goal,allowed,InventorySkills.observable(),128).status());
    }
}
