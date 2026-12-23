package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class InventoryRoomPlanningTest {
    @Test void stowsBeforeTakingIngredients(){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("storage.room_recipe_one_stack","storage.iron3.near","storage.stick2.near","workbench.access"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        for(String key:List.of("inventory.recipe_room3","inventory.pick_room","inventory.iron3","inventory.stick2"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.ABSENT,100,3000));
        var world=new WorldModel("vitia",1,facts);
        var skills=new SkillLibrary("vitia",InventorySkills.catalog());
        var d=ProblemSolver.solve(world,skills,101,Set.of("work.crafting.completed"),InventorySkills.shadowSkills(),InventorySkills.observable(),128);
        assertEquals(ProblemSolver.Status.READY,d.status());
        assertEquals(4,d.steps().size());
        assertEquals(InventorySkills.STOW,d.steps().getFirst().id());
        assertEquals(InventorySkills.CRAFT_PICK,d.steps().getLast().id());
    }
}
