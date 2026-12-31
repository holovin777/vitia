package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ShadowRuntimeTest {
    private BridgeContract.Snapshot snapshot(Map<String,WorldModel.Truth> facts){
        var observations=new HashMap<String,WorldModel.Observation>();
        facts.forEach((k,v)->observations.put(k,new WorldModel.Observation(v,100,3000)));
        return new BridgeContract.Snapshot(1,UUID.randomUUID(),new WorldModel("vitia",1,observations),Set.of(InventorySkills.CRAFT_BREAD,InventorySkills.PORTABLE_BREAD,InventorySkills.EAT_BREAD),100);
    }
    @Test void defenseRequiresPermissionAndPreemptsRest(){
        var base=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"defense.melee.reachable",WorldModel.Truth.PRESENT,"refuge.rest.reachable",WorldModel.Truth.PRESENT));
        assertFalse(ShadowRuntime.assess(base,101).hypotheticalSteps().contains(InventorySkills.DEFEND));
        var allowed=new BridgeContract.Snapshot(base.protocol(),base.session(),base.world(),Set.of(InventorySkills.DEFEND,InventorySkills.REST),base.sampledAt());
        assertEquals(List.of(InventorySkills.DEFEND),ShadowRuntime.assess(allowed,101).hypotheticalSteps());
    }
    @Test void restRequiresObservedShelterAndPermission(){
        var base=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"refuge.rest.reachable",WorldModel.Truth.PRESENT));
        assertFalse(ShadowRuntime.assess(base,101).hypotheticalSteps().contains(InventorySkills.REST));
        var allowed=new BridgeContract.Snapshot(base.protocol(),base.session(),base.world(),Set.of(InventorySkills.REST),base.sampledAt());
        assertEquals(List.of(InventorySkills.REST),ShadowRuntime.assess(allowed,101).hypotheticalSteps());
    }
    @Test void rejectsStaleAndFutureSnapshots(){
        var s=snapshot(Map.of());
        assertEquals("STALE_OR_INCOMPATIBLE",ShadowRuntime.assess(s,3100).status());
        assertEquals("STALE_OR_INCOMPATIBLE",ShadowRuntime.assess(s,99).status());
    }
    @Test void unavailableBodyDoesNotPlan(){
        assertEquals("BODY_UNAVAILABLE",ShadowRuntime.assess(snapshot(Map.of()),101).status());
    }
    @Test void prioritizesHealthWithoutIssuingActions(){
        var a=ShadowRuntime.assess(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.health.ready",WorldModel.Truth.ABSENT)),101);
        assertEquals(Set.of("body.health.ready"),a.goal());assertEquals("BLOCKED",a.status());assertTrue(a.hypotheticalSteps().isEmpty());
    }
    @Test void asksForMissingHealthObservation(){
        var a=ShadowRuntime.assess(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT)),101);
        assertEquals("NEED_OBSERVATION",a.status());assertEquals(Set.of("body.health.ready"),a.observe());
    }
    @Test void hungerPlansBreadBeforeOrdinaryWork(){
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.alive","body.health.ready","inventory.wheat3","inventory.bread_room","workbench.access"))
            facts.put(key,WorldModel.Truth.PRESENT);
        facts.put("body.food.ready",WorldModel.Truth.ABSENT);
        facts.put("inventory.bread",WorldModel.Truth.ABSENT);
        var a=ShadowRuntime.assess(snapshot(facts),101);
        assertEquals("FOOD_READY",a.status());
        assertEquals(Set.of("inventory.bread"),a.goal());
        assertEquals(List.of(InventorySkills.CRAFT_BREAD),a.hypotheticalSteps());
        facts.put("workbench.access",WorldModel.Truth.ABSENT);
        facts.put("workbench.portable_site",WorldModel.Truth.PRESENT);
        assertEquals(List.of(InventorySkills.PORTABLE_BREAD),ShadowRuntime.assess(snapshot(facts),101).hypotheticalSteps());
        facts.put("workbench.portable_site",WorldModel.Truth.ABSENT);
        assertEquals("FOOD_BLOCKED",ShadowRuntime.assess(snapshot(facts),101).status());
    }
    @Test void hungryBodyUsesCarriedBreadBeforeOtherWork(){
        var a=ShadowRuntime.assess(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.food.ready",WorldModel.Truth.ABSENT,"inventory.bread",WorldModel.Truth.PRESENT)),101);
        assertEquals("FOOD_READY",a.status());
        assertEquals(List.of(InventorySkills.EAT_BREAD),a.hypotheticalSteps());
        assertEquals(Set.of("body.food.improved"),a.goal());
    }
    @Test void proposesPartialRecoveryWithoutClaimingSixSlots(){
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","storage.room_recipe_one_stack"))
            facts.put(key,WorldModel.Truth.PRESENT);
        facts.put("inventory.free6",WorldModel.Truth.ABSENT);
        facts.put("inventory.recipe_room3",WorldModel.Truth.ABSENT);
        var a=ShadowRuntime.assess(snapshot(facts),101);
        assertEquals("READY",a.status());
        assertEquals(Set.of("inventory.recipe_room3"),a.goal());
        assertEquals(List.of(InventorySkills.STOW),a.hypotheticalSteps());
        facts.put("inventory.recipe_room3",WorldModel.Truth.PRESENT);
        assertEquals("CAPACITY_LIMITED",ShadowRuntime.assess(snapshot(facts),101).status());
        facts.put("inventory.recipe_room3",WorldModel.Truth.ABSENT);
        facts.put("storage.room_recipe_one_stack",WorldModel.Truth.ABSENT);
        assertEquals("BLOCKED",ShadowRuntime.assess(snapshot(facts),101).status());
    }
    @Test void hungryAndInjuredBodyCanHarvestReachableWheat(){
        var base=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,
            "body.health.ready",WorldModel.Truth.ABSENT,"body.food.ready",WorldModel.Truth.ABSENT,
            "inventory.bread",WorldModel.Truth.ABSENT,"inventory.wheat3",WorldModel.Truth.ABSENT,
            "farm.wheat.reachable",WorldModel.Truth.PRESENT));
        var allowed=new BridgeContract.Snapshot(base.protocol(),base.session(),base.world(),Set.of(InventorySkills.HARVEST),base.sampledAt());
        var a=ShadowRuntime.assess(allowed,101);
        assertEquals("FOOD_HARVEST",a.status());
        assertEquals(List.of(InventorySkills.HARVEST),a.hypotheticalSteps());
        assertFalse(ShadowRuntime.assess(base,101).hypotheticalSteps().contains(InventorySkills.HARVEST));
    }
    @Test void starvationRecoveryReplansFromMeasuredInventoryAndHunger(){
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.alive","farm.wheat.reachable","inventory.bread_room","workbench.portable_site"))
            facts.put(key,WorldModel.Truth.PRESENT);
        for(String key:List.of("body.health.ready","body.food.ready","inventory.bread","inventory.wheat3","workbench.access"))
            facts.put(key,WorldModel.Truth.ABSENT);
        var base=snapshot(facts);
        var harvest=new BridgeContract.Snapshot(1,base.session(),base.world(),Set.of(InventorySkills.HARVEST),100);
        assertEquals(List.of(InventorySkills.HARVEST),ShadowRuntime.assess(harvest,101).hypotheticalSteps());
        facts.put("inventory.wheat3",WorldModel.Truth.PRESENT);
        assertEquals(List.of(InventorySkills.PORTABLE_BREAD),ShadowRuntime.assess(snapshot(facts),101).hypotheticalSteps());
        facts.put("inventory.wheat3",WorldModel.Truth.ABSENT);
        facts.put("inventory.bread",WorldModel.Truth.PRESENT);
        assertEquals(List.of(InventorySkills.EAT_BREAD),ShadowRuntime.assess(snapshot(facts),101).hypotheticalSteps());
        facts.put("body.food.ready",WorldModel.Truth.PRESENT);
        assertFalse(ShadowRuntime.assess(snapshot(facts),101).hypotheticalSteps().contains(InventorySkills.EAT_BREAD));
    }
    @Test void optionalReserveCannotPreventSafeReturnButHungerAndPendingCraftCan(){
        var a=new ShadowRuntime.Assessment("FOOD_PROVISION_BLOCKED",Set.of("inventory.food.reserve30"),List.of(),Set.of());
        var healthy=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.food.ready",WorldModel.Truth.PRESENT,"body.health.ready",WorldModel.Truth.PRESENT));
        assertTrue(ShadowRuntime.homeReturnMayFollow(healthy,a,101,"IDLE"));
        assertTrue(ShadowRuntime.homeReturnMayFollow(healthy,a,101,"FORBIDDEN"));
        assertFalse(ShadowRuntime.homeReturnMayFollow(healthy,a,101,"WAITING"));
        assertFalse(ShadowRuntime.homeReturnMayFollow(healthy,new ShadowRuntime.Assessment("FOOD_PROVISION",a.goal(),List.of(InventorySkills.CRAFT_BREAD),Set.of()),101,"IDLE"));
        assertFalse(ShadowRuntime.homeReturnMayFollow(snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.food.ready",WorldModel.Truth.ABSENT,"body.health.ready",WorldModel.Truth.PRESENT)),a,101,"IDLE"));
    }
    @Test void shelteredFoodPreparationAndMineCapacityUseOneVerifiedDeposit(){
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","body.sheltered","inventory.bread","inventory.recipe_room3","storage.room_recipe_one_stack"))facts.put(key,WorldModel.Truth.PRESENT);
        for(String key:List.of("inventory.food.reserve30","inventory.bread_room","inventory.free6"))facts.put(key,WorldModel.Truth.ABSENT);
        var base=snapshot(facts);
        var allowed=new BridgeContract.Snapshot(1,base.session(),base.world(),Set.of(InventorySkills.STOW),100);
        assertEquals(List.of(InventorySkills.STOW),ShadowRuntime.assess(allowed,101).hypotheticalSteps());
        assertTrue(ShadowRuntime.assess(base,101).hypotheticalSteps().isEmpty());
        facts.put("inventory.food.reserve30",WorldModel.Truth.PRESENT);
        base=snapshot(facts);
        allowed=new BridgeContract.Snapshot(1,base.session(),base.world(),Set.of(InventorySkills.STOW),100);
        var a=ShadowRuntime.assess(allowed,101);
        assertEquals(Set.of("work.storage.transferred"),a.goal());
        assertEquals(List.of(InventorySkills.STOW),a.hypotheticalSteps());
        facts.put("inventory.free6",WorldModel.Truth.PRESENT);
        assertTrue(ShadowRuntime.assess(snapshot(facts),101).hypotheticalSteps().isEmpty());
    }
    @Test void blockedOptionalReserveCanYieldButNotHungerOrExecutableFood(){
        var a=new ShadowRuntime.Assessment("FOOD_PROVISION_BLOCKED",Set.of("inventory.food.reserve30"),List.of(),Set.of());
        var s=snapshot(Map.of("body.alive",WorldModel.Truth.PRESENT,"body.food.ready",WorldModel.Truth.PRESENT,"body.health.ready",WorldModel.Truth.PRESENT));
        assertTrue(ShadowRuntime.mayYieldFood(s,a,101));
        assertFalse(ShadowRuntime.mayYieldFood(s,new ShadowRuntime.Assessment("FOOD_PROVISION",a.goal(),List.of(InventorySkills.CRAFT_BREAD),Set.of()),101));
        assertFalse(ShadowRuntime.mayYieldFood(snapshot(Map.of("body.food.ready",WorldModel.Truth.ABSENT,"body.health.ready",WorldModel.Truth.PRESENT)),a,101));
    }
    @Test void resolvedReceiptTriggersOnlyOneBoundedFreshPoll(){
        assertEquals(100,ShadowRuntime.pollDelay("RESOLVED","FRESH"));
        assertEquals(500,ShadowRuntime.pollDelay("WAITING","FRESH"));
        assertEquals(500,ShadowRuntime.pollDelay("RESOLVED","STALE"));
        assertEquals(500,ShadowRuntime.pollDelay("IDLE","FRESH"));
    }
}
