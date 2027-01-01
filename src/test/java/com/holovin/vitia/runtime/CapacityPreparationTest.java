package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CapacityPreparationTest {
    private static final WorldModel.Truth YES=WorldModel.Truth.PRESENT, NO=WorldModel.Truth.ABSENT;
    private static BridgeContract.Snapshot snapshot(Map<String,WorldModel.Truth> values,Set<String> permitted){
        var facts=new HashMap<String,WorldModel.Observation>();
        values.forEach((key,value)->facts.put(key,new WorldModel.Observation(value,100,3000)));
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),permitted,100);
    }
    private static Map<String,WorldModel.Truth> packed(){
        var values=new HashMap<String,WorldModel.Truth>();
        for(String fact:List.of("body.alive","body.health.ready","body.food.ready","body.sheltered",
                "inventory.food.reserve30","inventory.food.reserve55","inventory.pick.ready",
                "inventory.iron_pickaxe","inventory.torch6","inventory.bread","inventory.recipe_room3",
                "storage.room_recipe_one_stack","home.door.reachable","home.return.window",ExpeditionSafety.POLICY))values.put(fact,YES);
        values.put("inventory.free6",NO);values.put("world.daylight",NO);
        return values;
    }
    @Test void reportLoadoutCanUnloadTwoEqualPicksAndExtraSeedStack(){
        assertTrue(CapacityPreparation.sparePick(250,250));
        assertTrue(CapacityPreparation.sparePick(53,250));
        assertFalse(CapacityPreparation.sparePick(250,53));
        assertFalse(CapacityPreparation.sparePick(250,0));
        assertFalse(CapacityPreparation.sparePick(53,71));
        assertFalse(CapacityPreparation.sparePick(0,250));
        assertTrue(CapacityPreparation.seedSurplus(59,2));
        assertFalse(CapacityPreparation.seedSurplus(59,57));
    }
    @Test void safeNightStowPrecedesDoorAndMiningRequiresObservedFreeSlots(){
        var f=packed();
        var skills=Set.of(InventorySkills.STOW,InventorySkills.HOME_DOOR);
        for(int slots=24;slots>21;slots--){
            var live=snapshot(f,skills);
            assertEquals("CAPACITY_PREPARATION",ShadowRuntime.assess(live,101).status());
            assertEquals(List.of(InventorySkills.STOW),ShadowRuntime.assess(live,101).hypotheticalSteps());
            assertFalse(ExpeditionSafety.mineReady(live.world(),101));
        }
        f.put("inventory.free6",YES);
        assertTrue(ExpeditionSafety.mineReady(snapshot(f,skills).world(),101));
        assertNotEquals("CAPACITY_PREPARATION",ShadowRuntime.assess(snapshot(f,skills),101).status());
    }
    @Test void stowCannotOverrideEmergencyReturnOrEating(){
        var f=packed();f.put("body.sheltered",NO);
        var skills=Set.of(InventorySkills.STOW,InventorySkills.HOME_DOOR,InventorySkills.EAT_BREAD);
        assertEquals(List.of(InventorySkills.HOME_DOOR),ShadowRuntime.assess(snapshot(f,skills),101).hypotheticalSteps());
        f.put("body.food.ready",NO);
        assertEquals(List.of(InventorySkills.EAT_BREAD),ShadowRuntime.assess(snapshot(f,skills),101).hypotheticalSteps());
    }
    @Test void readyPickDoesNotOfferAnotherPickOrIngredients(){
        var f=packed();
        for(String fact:List.of("inventory.iron3","inventory.stick2","inventory.pick_room","workbench.access","storage.bamboo4.near","inventory.bamboo_room4"))f.put(fact,YES);
        var live=snapshot(f,Set.of(InventorySkills.CRAFT_PICK,InventorySkills.TAKE_BAMBOO));
        assertTrue(CraftOpportunity.next(live,101).isEmpty());
    }
    @Test void openDoorChangesDestinationFromInteriorToExteriorAndRetryIsBounded(){
        var closed=Map.of(0,List.of(1),1,List.of(0),2,List.<Integer>of(),3,List.<Integer>of());
        var open=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2));
        assertEquals(Optional.of(1),DeparturePolicy.next(0,false,closed::get,n->n==1,n->n==3,n->Math.abs(n-2)));
        assertEquals(Optional.empty(),DeparturePolicy.next(1,false,closed::get,n->n==1,n->n==3,n->Math.abs(n-2)));
        assertEquals(Optional.of(2),DeparturePolicy.next(1,true,open::get,n->n==1,n->n==3,n->Math.abs(n-2)));
        assertEquals(Optional.of(3),DeparturePolicy.next(2,true,open::get,n->n==1,n->n==3,n->Math.abs(n-2)));
        assertTrue(DeparturePolicy.retry(null,1,100,101));
        assertFalse(DeparturePolicy.retry(1,1,100,101));
        assertTrue(DeparturePolicy.retry(1,1,100,30100));
        assertTrue(DeparturePolicy.retry(1,2,100,101));
    }
}
