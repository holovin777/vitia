package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class SpatialMissionPlannerTest {
    @TempDir Path root;
    @Test void plansToRememberedWorkshopButAvoidsFailure()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        long now=5000;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,Map.of("body.alive",present,"private.route.clear."+w+"."+a+"."+b+"."+now,present)),Set.of(),now);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.CRAFT);
        try(var store=new RouteStore(root.resolve("routes.db"))){
            store.rememberLandmark(new LandmarkMemory.Entry("vitia",w,SpatialGoalBinding.Place.WORKSHOP,c,100));
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(b,c),100,true,true),100);
            var result=SpatialMissionPlanner.plan(snapshot,intent,now,store);
            assertEquals(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,result.status());
            assertEquals(List.of(b,c),result.steps());assertTrue(result.rememberedTarget());
            var memory=new RouteMemory(10);memory.failed(new RoutePlanner.Edge(b,c),now);store.save("vitia",w,memory);
            assertEquals(SpatialMissionPlanner.Status.UNREACHABLE,SpatialMissionPlanner.plan(snapshot,intent,now,store).status());
        }
    }
    @Test void exploresLessConnectedNeighborAndAvoidsDeferredEdge()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64),d="e".repeat(64);
        long now=5000;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,Map.of("body.alive",present,"private.route.clear."+w+"."+a+"."+b+"."+now,present,"private.route.clear."+w+"."+a+"."+c+"."+now,present)),Set.of(),now);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.EXPLORE);
        try(var store=new RouteStore(root.resolve("explore.db"))){
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(b,d),100,true,true),100);
            assertEquals(List.of(c),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            var memory=new RouteMemory(10);memory.failed(new RoutePlanner.Edge(a,c),now);store.save("vitia",w,memory);
            assertEquals(List.of(b),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
        }
    }
    @Test void prospectingRetainsMiningIntentAndStopsAtAccessibleOre()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        long now=5000;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        facts.put("body.alive",present);
        facts.put("private.route.clear."+w+"."+a+"."+b+"."+now,present);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.MINE);
        UUID session=UUID.randomUUID();
        try(var store=new RouteStore(root.resolve("prospect.db"))){
            var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",1,facts),Set.of(),now);
            assertEquals(SpatialMissionPlanner.Status.TARGET_UNKNOWN,SpatialMissionPlanner.plan(snapshot,intent,now,store).status());
            facts.put("inventory.iron_pickaxe",present);
            snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",2,facts),Set.of(),now);
            var plan=SpatialMissionPlanner.plan(snapshot,intent,now,store);
            assertEquals(List.of(b),plan.steps());
            assertEquals(IntelligenceIntent.Goal.MINE,NavigationCommand.propose(snapshot,intent,plan,now).orElseThrow().goal());
            store.rememberLandmark(new LandmarkMemory.Entry("vitia",w,SpatialGoalBinding.Place.MINE_ENTRANCE,a,100));
            assertEquals(List.of(b),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            facts.put("mining.target.access",present);
            snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",3,facts),Set.of(),now);
            assertEquals(SpatialMissionPlanner.Status.AT_TARGET,SpatialMissionPlanner.plan(snapshot,intent,now,store).status());
        }
    }
}
