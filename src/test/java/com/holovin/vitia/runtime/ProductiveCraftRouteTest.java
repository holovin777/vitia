package com.holovin.vitia.runtime;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProductiveCraftRouteTest {
    @TempDir Path root;
    private static final String W="a".repeat(64), A="b".repeat(64), B="c".repeat(64);
    private static final long NOW=5000;
    private static WorldModel.Observation fact(WorldModel.Truth truth){return new WorldModel.Observation(truth,NOW,3000);}
    private static Map<String,WorldModel.Observation> base(){
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","private.route.clear."+W+"."+A+"."+B+"."+NOW))
            facts.put(key,fact(WorldModel.Truth.PRESENT));
        return facts;
    }
    private static BridgeContract.Snapshot snap(Map<String,WorldModel.Observation> facts,String... allowed){
        return new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,facts),Set.of(allowed),NOW);
    }
    @Test void storagePermissionAloneIsNotAJobButMissingReachableIngredientIs(){
        var f=base();
        var s=snap(f,NavigationCommand.SKILL,InventorySkills.TAKE_IRON,InventorySkills.STOW);
        assertEquals(Set.of(IntelligenceIntent.Goal.EXPLORE),CoreAffordances.evaluate(s,NOW));
        f.put("inventory.iron3",fact(WorldModel.Truth.ABSENT));
        f.put("inventory.recipe_room3",fact(WorldModel.Truth.PRESENT));
        f.put("storage.iron3.near",fact(WorldModel.Truth.PRESENT));
        s=snap(f,InventorySkills.TAKE_IRON);
        assertEquals(Optional.of(InventorySkills.TAKE_IRON),CraftOpportunity.next(s,NOW));
        assertTrue(CoreAffordances.evaluate(s,NOW).contains(IntelligenceIntent.Goal.CRAFT));
        f.put("inventory.iron3",fact(WorldModel.Truth.PRESENT));
        assertTrue(CraftOpportunity.next(snap(f,InventorySkills.TAKE_IRON),NOW).isEmpty());
    }
    @Test void directedCraftRequiresFreshWitnessAndRetainsIntent()throws Exception{
        var f=base();
        var intent=new IntelligenceIntent(3,NOW,IntelligenceIntent.Goal.CRAFT);
        try(var store=new RouteStore(root.resolve("productive.db"))){
            var s=snap(f,NavigationCommand.SKILL);
            assertFalse(CoreAffordances.evaluate(s,NOW).contains(IntelligenceIntent.Goal.CRAFT));
            assertTrue(SpatialMissionPlanner.plan(s,intent,NOW,store).steps().isEmpty());
            f.put("private.route.craft."+W+"."+A+"."+B,fact(WorldModel.Truth.PRESENT));
            s=snap(f,NavigationCommand.SKILL);
            assertTrue(CoreAffordances.evaluate(s,NOW).contains(IntelligenceIntent.Goal.CRAFT));
            var plan=SpatialMissionPlanner.plan(s,intent,NOW,store);
            assertEquals(List.of(B),plan.steps());
            var command=NavigationCommand.propose(s,intent,plan,NOW).orElseThrow();
            assertEquals(IntelligenceIntent.Goal.CRAFT,command.goal());
            assertEquals(NavigationCommand.Admission.ACCEPT,command.admit(s,intent,NOW,Set.of(),false));
            assertTrue(CoreAffordances.evaluate(s,NOW+3000).isEmpty());
        }
    }
    @Test void refusalBeforeReservationDoesNotBlockMovementButUncertainDeliveryDoes(){
        assertTrue(ShadowRuntime.navigationMayFollowCraft("FORBIDDEN"));
        for(String pending:List.of("WAITING","RECONCILE","DELIVERY_UNKNOWN","SENT_UNCONFIRMED","UNAVAILABLE"))
            assertFalse(ShadowRuntime.navigationMayFollowCraft(pending));
    }
}
