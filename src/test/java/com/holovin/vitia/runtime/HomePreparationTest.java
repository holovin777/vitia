package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HomePreparationTest {
    private static List<Integer> neighbors(int x){return switch(x){case 0->List.of(1);case 1->List.of(0,2);case 2->List.of(1,3);case 3->List.of(2);default->List.of();};}
    private static BridgeContract.Snapshot snapshot(long revision,Set<String> permitted,Map<String,WorldModel.Truth> values,UUID session){
        var facts=new HashMap<String,WorldModel.Observation>();
        values.forEach((k,v)->facts.put(k,new WorldModel.Observation(v,100,3000)));
        facts.put("body.alive",new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        return new BridgeContract.Snapshot(1,session,new WorldModel("vitia",revision,facts),permitted,100);
    }
    @Test void darkRouteRequiresActualLightReceiptAndFreshGeometry(){
        var lit=new HashSet<Integer>();
        var first=HomePreparation.plan(0,HomePreparationTest::neighbors,x->x==3,x->3-x,(a,b)->lit.contains(a)&&lit.contains(b));
        assertEquals(List.of(),first.steps());assertEquals(Optional.of(1),first.light());
        var session=UUID.randomUUID();
        var facts=Map.of("home.light.reachable",WorldModel.Truth.PRESENT);
        var live=snapshot(1,Set.of(InventorySkills.HOME_LIGHT),facts,session);
        var a=ShadowRuntime.assess(live,101);
        assertEquals(List.of(InventorySkills.HOME_LIGHT),a.hypotheticalSteps());
        var catalog=new HashMap<String,ActionPlanner.Action>();
        InventorySkills.catalog().forEach(skill->catalog.put(skill.id(),skill));
        var request=new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.HOME_LIGHT,200));
        var executor=new CoreTaskExecutor();
        int[] torches={2};
        var port=new CoreTaskExecutor.Port(){
            public boolean safe(){return torches[0]>1;}
            public CoreTaskExecutor.State step(){torches[0]--;lit.addAll(List.of(0,1));return CoreTaskExecutor.State.VERIFIED;}
            public void interrupt(){}
        };
        assertEquals(BridgeContract.Admission.ACCEPT,executor.start(request,live,101,3000,catalog,false,port));
        assertTrue(lit.isEmpty());assertEquals(2,torches[0]);
        assertEquals(CoreTaskExecutor.State.VERIFIED,executor.tick(session,102,true).orElseThrow().state());
        assertEquals(1,torches[0]);
        var next=HomePreparation.plan(0,HomePreparationTest::neighbors,x->x==3,x->3-x,(from,to)->lit.contains(from)&&lit.contains(to));
        assertEquals(List.of(1),next.steps());
        var blocked=HomePreparation.plan(0,x->x==1?List.of(0):neighbors(x),x->x==3,x->3-x,(from,to)->true);
        assertTrue(blocked.steps().isEmpty());assertTrue(blocked.light().isEmpty());
        assertEquals(BridgeContract.Admission.DUPLICATE,executor.start(request,live,103,3000,catalog,false,port));
    }
    @Test void brightBacktrackDoesNotPreventPreparingPrimaryRoute(){
        // 0 -> 1 -> 2 is the direct route; 0 -> 3 -> 4 -> 2 is longer and starts lit.
        var graph=Map.of(0,List.of(1,3),1,List.of(0,2),2,List.of(1,4),3,List.of(0,4),4,List.of(3,2));
        var plan=HomePreparation.plan(0,graph::get,x->x==2,x->x==2?0:x==1?1:2,(a,b)->a==0&&b==3||a==3&&b==0);
        assertTrue(plan.steps().isEmpty());assertEquals(Optional.of(1),plan.light());
    }
    @Test void pickPreparationUsesActualIngredientsAndHomePermission(){
        var session=UUID.randomUUID();var present=WorldModel.Truth.PRESENT;var absent=WorldModel.Truth.ABSENT;
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.sheltered","body.health.ready","body.food.ready","inventory.pick.worn","inventory.iron3","inventory.recipe_room3","storage.stick2.near","workbench.access","inventory.food.reserve30","inventory.free6"))facts.put(key,present);
        facts.put("inventory.stick2",absent);
        var live=snapshot(1,Set.of(InventorySkills.TAKE_STICKS,InventorySkills.RENEW_PICK),facts,session);
        assertEquals(List.of(InventorySkills.TAKE_STICKS),ShadowRuntime.assess(live,101).hypotheticalSteps());
        facts.put("inventory.stick2",present);
        live=snapshot(2,Set.of(InventorySkills.TAKE_STICKS,InventorySkills.RENEW_PICK),facts,session);
        assertEquals(List.of(InventorySkills.RENEW_PICK),ShadowRuntime.assess(live,101).hypotheticalSteps());
        facts.put("inventory.pick.worn",absent);facts.put("inventory.pick.ready",present);
        facts.put("inventory.food.reserve55",absent);facts.put("inventory.bread",present);
        live=snapshot(3,Set.of(),facts,session);
        assertEquals("inventory.food.reserve55",IntelligenceIntent.foodReserveTarget(live.world(),101));
        assertEquals("FOOD_PROVISION_BLOCKED",ShadowRuntime.assess(live,101).status());
        facts.put("inventory.food.reserve55",present);
        live=snapshot(4,Set.of(),facts,session);
        assertFalse(IntelligenceIntent.daytimeProvisionNeeded(live.world(),101));
    }
    @Test void storedBambooCanCompleteMissingPickPrerequisite(){
        var session=UUID.randomUUID();var present=WorldModel.Truth.PRESENT;var absent=WorldModel.Truth.ABSENT;
        var facts=new HashMap<String,WorldModel.Truth>();
        for(String key:List.of("body.sheltered","body.health.ready","body.food.ready","inventory.pick.worn","inventory.iron3","inventory.bamboo_room4","inventory.sticks_room2","storage.bamboo4.near","workbench.access","inventory.food.reserve30","inventory.free6"))facts.put(key,present);
        facts.put("inventory.stick2",absent);facts.put("inventory.bamboo4",absent);
        var allowed=Set.of(InventorySkills.TAKE_BAMBOO,InventorySkills.BAMBOO_STICKS,InventorySkills.RENEW_PICK);
        assertEquals(List.of(InventorySkills.TAKE_BAMBOO),ShadowRuntime.assess(snapshot(1,allowed,facts,session),101).hypotheticalSteps());
        facts.put("inventory.bamboo4",present);
        assertEquals(List.of(InventorySkills.BAMBOO_STICKS),ShadowRuntime.assess(snapshot(2,allowed,facts,session),101).hypotheticalSteps());
        facts.put("inventory.stick2",present);
        assertEquals(List.of(InventorySkills.RENEW_PICK),ShadowRuntime.assess(snapshot(3,allowed,facts,session),101).hypotheticalSteps());
    }
    @Test void doorActionNeverFollowsMissingPermission(){
        var facts=Map.of("home.door.reachable",WorldModel.Truth.PRESENT);
        var id=UUID.randomUUID();
        assertEquals(List.of(InventorySkills.HOME_DOOR),ShadowRuntime.assess(snapshot(1,Set.of(InventorySkills.HOME_DOOR),facts,id),101).hypotheticalSteps());
        assertTrue(ShadowRuntime.assess(snapshot(2,Set.of(),facts,id),101).hypotheticalSteps().isEmpty());
    }
}
