package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class StoragePlanningTest {
    private WorldModel world(boolean near){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("inventory.recipe_room3","inventory.pick_room","workbench.access","storage.iron3","storage.stick2"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        for(String key:List.of("inventory.iron3","inventory.stick2","inventory.iron_pickaxe"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.ABSENT,100,3000));
        for(String key:List.of("storage.iron3.near","storage.stick2.near"))
            facts.put(key,new WorldModel.Observation(near?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,100,3000));
        return new WorldModel("vitia",1,facts);
    }
    private ProblemSolver.Decision plan(WorldModel w){
        return ProblemSolver.solve(w,new SkillLibrary("vitia",InventorySkills.catalog()),101,Set.of("inventory.iron_pickaxe"),InventorySkills.shadowSkills(),InventorySkills.observable(),128);
    }
    @Test void retrievesBothIngredientsBeforeCrafting(){
        var d=plan(world(true));
        assertEquals(ProblemSolver.Status.READY,d.status());
        var ids=d.steps().stream().map(ActionPlanner.Action::id).toList();
        assertEquals(3,ids.size());
        assertEquals(Set.of(InventorySkills.TAKE_IRON,InventorySkills.TAKE_STICKS),Set.copyOf(ids.subList(0,2)));
        assertEquals(InventorySkills.CRAFT_PICK,ids.get(2));
    }
    @Test void remoteStockIsNotImmediateAccess(){
        assertEquals(ProblemSolver.Status.BLOCKED,plan(world(false)).status());
    }
}
