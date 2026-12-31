package com.holovin.vitia.runtime;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class FoodAccessTest {
    @TempDir Path root;
    private static final long NOW=1000;
    private static final String WORLD="a".repeat(64);
    private static String cell(int i){return Integer.toHexString(i+1).repeat(64);}
    private static final Map<String,ActionPlanner.Action> SKILLS=new HashMap<>();
    static {InventorySkills.catalog().forEach(a->SKILLS.put(a.id(),a));}

    private static BridgeContract.Snapshot snapshot(UUID session,long revision,Set<String> permitted,Set<String> present,Set<String> absent){
        var facts=new HashMap<String,WorldModel.Observation>();
        present.forEach(k->facts.put(k,new WorldModel.Observation(WorldModel.Truth.PRESENT,NOW,3000)));
        absent.forEach(k->facts.put(k,new WorldModel.Observation(WorldModel.Truth.ABSENT,NOW,3000)));
        return new BridgeContract.Snapshot(1,session,new WorldModel("vitia",revision,facts),permitted,NOW);
    }

    private static List<Integer> edges(int at,boolean open){
        var next=new ArrayList<Integer>();
        if(at>0&&(open||at!=2))next.add(at-1);
        if(at<4&&(open||at!=1))next.add(at+1);
        return next;
    }

    @Test void ownedDoorApproachThenHarvestCraftAndEatWithMeasuredPhysicalPorts()throws Exception{
        var session=UUID.randomUUID();
        var executor=new CoreTaskExecutor();
        boolean[] door={false};int[] wheat={2},ripe={118},bread={0},food={5};
        long revision=1;
        try(var routes=new RouteStore(root.resolve("food-access.db"))){
            int at=0;
            // Closed door cannot be traversed. A verified inner doorstep is reachable.
            assertTrue(FoodApproach.progressHop(at,x->edges(x,door[0]),x->x==4,x->4-x).isEmpty());
            assertTrue(FoodAccess.doorNeeded(false,true,ripe[0]>0,true));
            assertEquals(Optional.of(1),FoodApproach.progressHop(at,x->edges(x,door[0]),x->x==1,x->Math.abs(1-x)));
            var prior=movement(session,revision++,0,1);
            assertEquals(List.of(cell(1)),SpatialMissionPlanner.plan(prior,IntelligenceIntent.survival(prior,NOW).orElseThrow(),NOW,routes).steps());
            at=1;
            var live=snapshot(session,revision++,Set.of(InventorySkills.HOME_DOOR),
                Set.of("body.alive","home.door.reachable",FoodAccess.DOOR,FoodAccess.CONSTRAINED,"body.sheltered"),
                Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
            var assessment=ShadowRuntime.assess(live,NOW);
            assertEquals("FOOD_DOOR",assessment.status());
            assertTrue(CoreAffordances.evaluate(live,NOW).contains(IntelligenceIntent.Goal.EAT));
            var request=request(live,InventorySkills.HOME_DOOR);
            var doorPort=new CoreTaskExecutor.Port(){
                public boolean safe(){return !door[0]&&FoodAccess.window(true,true,true,true,true);}
                public CoreTaskExecutor.State step(){door[0]=true;return CoreTaskExecutor.State.VERIFIED;}
                public void interrupt(){}
            };
            assertEquals(BridgeContract.Admission.ACCEPT,executor.start(request,live,NOW,3000,SKILLS,false,doorPort));
            assertFalse(door[0]);assertEquals(CoreTaskExecutor.State.VERIFIED,executor.tick(session,NOW+1,true).orElseThrow().state());
            assertTrue(door[0]);
            // Re-evaluate the shortest verified route after each physical arrival.
            while(at!=4){
                int next=FoodApproach.progressHop(at,x->edges(x,door[0]),x->x==4,x->4-x).orElseThrow();
                assertEquals(at+1,next);
                live=movement(session,revision++,at,next);
                var intent=IntelligenceIntent.survival(live,NOW).orElseThrow();
                var plan=SpatialMissionPlanner.plan(live,intent,NOW,routes);
                var command=NavigationCommand.propose(live,intent,plan,NOW).orElseThrow();
                assertEquals(NavigationCommand.Admission.ACCEPT,command.admit(live,intent,NOW,Set.of(),false));
                at=next;
            }
            live=snapshot(session,revision++,Set.of(InventorySkills.HARVEST),
                Set.of("body.alive","farm.wheat.reachable"),Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
            assertEquals(List.of(InventorySkills.HARVEST),ShadowRuntime.assess(live,NOW).hypotheticalSteps());
            assertEquals(BridgeContract.Admission.ACCEPT,executor.start(request(live,InventorySkills.HARVEST),live,NOW,3000,SKILLS,false,new CoreTaskExecutor.Port(){
                public boolean safe(){return ripe[0]>0;}
                public CoreTaskExecutor.State step(){ripe[0]--;wheat[0]++;return CoreTaskExecutor.State.VERIFIED;}
                public void interrupt(){}
            }));
            assertEquals(CoreTaskExecutor.State.VERIFIED,executor.tick(session,NOW+1,true).orElseThrow().state());
            assertEquals(117,ripe[0]);assertEquals(3,wheat[0]);
            var craft=new CraftTickExecutor();
            var port=new BreadExecution.Port(){
                public BreadExecution.Stock stock(){return new BreadExecution.Stock(wheat[0],bread[0],1);}
                public boolean safe(String skill){return true;}
                public boolean craftOne(String skill){if(wheat[0]<3)return false;wheat[0]-=3;bread[0]++;return true;}
                public BreadExecution.Result resource(String skill){
                    if(!skill.equals(InventorySkills.EAT_BREAD)||bread[0]==0)return BreadExecution.Result.REFUSED;
                    bread[0]--;food[0]+=5;return BreadExecution.Result.VERIFIED;
                }
            };
            live=snapshot(session,revision++,Set.of(InventorySkills.PORTABLE_BREAD),
                Set.of("body.alive","inventory.wheat3","inventory.bread_room","workbench.portable_site"),
                Set.of("body.food.ready","inventory.bread","workbench.access"));
            assertEquals(List.of(InventorySkills.PORTABLE_BREAD),ShadowRuntime.assess(live,NOW).hypotheticalSteps());
            assertEquals(BreadExecution.Result.VERIFIED,craft.execute(request(live,InventorySkills.PORTABLE_BREAD),live,NOW,3000,SKILLS,false,port,()->BreadExecution.Result.REFUSED).execution());
            live=snapshot(session,revision,Set.of(InventorySkills.EAT_BREAD),Set.of("body.alive","inventory.bread"),Set.of("body.food.ready"));
            assertEquals(List.of(InventorySkills.EAT_BREAD),ShadowRuntime.assess(live,NOW).hypotheticalSteps());
            assertEquals(BreadExecution.Result.VERIFIED,craft.execute(request(live,InventorySkills.EAT_BREAD),live,NOW,3000,SKILLS,false,port,()->port.resource(InventorySkills.EAT_BREAD)).execution());
            assertEquals(0,wheat[0]);assertEquals(0,bread[0]);assertEquals(10,food[0]);
        }
    }

    private static BridgeContract.Request request(BridgeContract.Snapshot live,String skill){
        return new BridgeContract.Request(1,live.session(),new ActionExecutor.Command(UUID.randomUUID(),"vitia",live.world().revision(),skill,NOW+2000));
    }
    private static BridgeContract.Snapshot movement(UUID session,long revision,int from,int to){
        return snapshot(session,revision,Set.of(NavigationCommand.SKILL),
            Set.of("body.alive",FoodAccess.CONSTRAINED,"private.route.clear."+WORLD+"."+cell(from)+"."+cell(to)+"."+NOW,
                "private.route.food."+WORLD+"."+cell(from)+"."+cell(to)),
            Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
    }
    @Test void knownBlockedFoodNeverRevertsToIndoorWandering()throws Exception{
        var live=snapshot(UUID.randomUUID(),1,Set.of(NavigationCommand.SKILL),
            Set.of("body.alive",FoodAccess.CONSTRAINED,"body.sheltered","private.route.clear."+WORLD+"."+cell(0)+"."+cell(1)+"."+NOW),
            Set.of("body.food.ready","inventory.bread","inventory.wheat3"));
        try(var routes=new RouteStore(root.resolve("blocked.db"))){
            assertEquals(SpatialMissionPlanner.Status.TARGET_UNKNOWN,SpatialMissionPlanner.plan(live,IntelligenceIntent.survival(live,NOW).orElseThrow(),NOW,routes).status());
        }
    }
    @Test void doorNeedsRealSourceAndDaylightAndRecipeSpace(){
        assertFalse(FoodAccess.window(false,true,true,true,true));
        assertFalse(FoodAccess.window(true,false,true,true,true));
        assertFalse(FoodAccess.window(true,true,true,false,true));
        assertFalse(FoodAccess.doorNeeded(false,true,false,true));
        assertFalse(FoodAccess.doorNeeded(true,true,true,true));
        assertTrue(FoodAccess.doorNeeded(true,false,false,true));
        assertFalse(FoodAccess.doorNeeded(true,false,false,false));
        assertTrue(FoodAccess.doorNeeded(false,true,true,true));
    }
    @Test void shortestProgressIgnoresLongerRecentlyUnusedDetour(){
        var graph=Map.of(0,List.of(1,3),1,List.of(0,2),2,List.of(1,4),3,List.of(0,5),4,List.of(2,5),5,List.of(3,4));
        assertEquals(Optional.of(1),FoodApproach.progressHop(0,graph::get,x->x==2,x->x==1?100:0));
        assertEquals(Optional.of(2),FoodApproach.progressHop(1,graph::get,x->x==2,x->0));
    }
}
