package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreparationAccessTest {
    private static final WorldModel.Truth YES=WorldModel.Truth.PRESENT, NO=WorldModel.Truth.ABSENT;
    private static final String W="a".repeat(64), A="b".repeat(64), B="c".repeat(64);
    private static final UUID SESSION=UUID.randomUUID();
    private static BridgeContract.Snapshot snapshot(Map<String,WorldModel.Truth> values,Set<String> permitted){
        var facts=new HashMap<String,WorldModel.Observation>();
        values.forEach((key,value)->facts.put(key,new WorldModel.Observation(value,100,3000)));
        return new BridgeContract.Snapshot(BridgeContract.VERSION,SESSION,new WorldModel("vitia",1,facts),permitted,100);
    }
    private static Map<String,WorldModel.Truth> preparation(){
        var values=new HashMap<String,WorldModel.Truth>();
        for(String fact:List.of("body.alive","body.food.ready","body.health.ready","world.daylight",
                "inventory.pick.worn","inventory.iron3","inventory.free6","inventory.bread",
                "inventory.bamboo_room4","inventory.sticks_room2","inventory.recipe_room3",
                PreparationAccess.WINDOW,ExpeditionSafety.POLICY,ExpeditionSafety.fact(W,A,B),
                PreparationAccess.fact(W,A,B),"private.route.craft."+W+"."+A+"."+B))values.put(fact,YES);
        for(String fact:List.of("world.thunder","inventory.food.reserve30","inventory.food.reserve55","inventory.stick2","inventory.bamboo4","body.sheltered"))values.put(fact,NO);
        return values;
    }
    @Test void lowReserveEquipmentEdgeRequiresFreshExactReturnProof(){
        var facts=preparation();
        var live=snapshot(facts,Set.of(NavigationCommand.SKILL));
        assertTrue(PreparationAccess.edgeAllowed(live.world(),W,A,B,101));
        assertFalse(PreparationAccess.edgeAllowed(live.world(),W,B,A,101));
        assertFalse(PreparationAccess.edgeAllowed(live.world(),W,A,B,3100));
        facts.remove(ExpeditionSafety.fact(W,A,B));
        assertFalse(PreparationAccess.edgeAllowed(snapshot(facts,Set.of()).world(),W,A,B,101));
        facts.put(ExpeditionSafety.fact(W,A,B),YES);
        for(String key:List.of("world.daylight","body.food.ready","body.health.ready")){
            facts.put(key,NO);
            assertFalse(PreparationAccess.edgeAllowed(snapshot(facts,Set.of()).world(),W,A,B,101));
            facts.put(key,YES);
        }
        facts.put("world.thunder",YES);
        assertFalse(PreparationAccess.edgeAllowed(snapshot(facts,Set.of()).world(),W,A,B,101));
    }
    @Test void missingBambooCanBePreparedOutsideBeforeFullMiningReserve(){
        var facts=preparation();
        facts.put("storage.bamboo4.near",YES);
        var skills=Set.of(InventorySkills.TAKE_BAMBOO,InventorySkills.BAMBOO_STICKS,InventorySkills.RENEW_PICK);
        assertEquals(List.of(InventorySkills.TAKE_BAMBOO),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
        facts.put("inventory.bamboo4",YES);
        assertEquals(List.of(InventorySkills.BAMBOO_STICKS),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
        facts.put("inventory.stick2",YES);
        facts.put("workbench.access",YES);
        assertEquals(List.of(InventorySkills.RENEW_PICK),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
        facts.put("inventory.pick.worn",NO);facts.put("inventory.pick.ready",YES);
        assertFalse(ExpeditionSafety.mineReady(snapshot(facts,skills).world(),101));
        facts.put("inventory.food.reserve30",YES);facts.put("inventory.food.reserve55",YES);facts.put("inventory.torch6",YES);
        assertTrue(ExpeditionSafety.mineReady(snapshot(facts,skills).world(),101));
    }
    @Test void harvestAndCraftArePreferredOverEquipmentWhenFoodIsActionable(){
        var facts=preparation();
        facts.put("farm.wheat.reachable",YES);facts.put("inventory.wheat3",NO);
        facts.put("inventory.bread_room",YES);facts.put("workbench.access",YES);
        facts.put("storage.bamboo4.near",YES);
        var skills=Set.of(InventorySkills.HARVEST,InventorySkills.CRAFT_BREAD,InventorySkills.TAKE_BAMBOO);
        assertEquals(List.of(InventorySkills.HARVEST),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
        facts.put("inventory.wheat3",YES);
        assertEquals(List.of(InventorySkills.CRAFT_BREAD),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
        facts.put("inventory.wheat3",NO);facts.put("farm.wheat.reachable",NO);
        assertEquals(List.of(InventorySkills.TAKE_BAMBOO),ShadowRuntime.assess(snapshot(facts,skills),101).hypotheticalSteps());
    }
    @Test void exceptionOnlyPermitsMissingPickIngredients(){
        assertTrue(PreparationAccess.missingIngredient(InventorySkills.TAKE_BAMBOO,true,3,1,0));
        assertFalse(PreparationAccess.missingIngredient(InventorySkills.TAKE_BAMBOO,true,3,2,0));
        assertFalse(PreparationAccess.missingIngredient(InventorySkills.TAKE_BAMBOO,true,3,1,4));
        assertFalse(PreparationAccess.missingIngredient(InventorySkills.TAKE_BAMBOO,false,3,1,0));
        assertFalse(PreparationAccess.missingIngredient(InventorySkills.STOW,true,3,1,0));
    }
}
