package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class SpatialMissionPlannerTest {
    @TempDir Path root;
    @Test void timberOfferAndDirectedMovementRequireVerifiedStandEvidence()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);long now=5000;
        var yes=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","private.route.clear."+w+"."+a+"."+b+"."+now))facts.put(key,yes);
        var session=UUID.randomUUID();var intent=new IntelligenceIntent(42,now,IntelligenceIntent.Goal.GATHER);
        try(var store=new RouteStore(root.resolve("timber.db"))){
            var s=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),now);
            assertFalse(CoreAffordances.evaluate(s,now).contains(IntelligenceIntent.Goal.GATHER));
            assertTrue(SpatialMissionPlanner.plan(s,intent,now,store).steps().isEmpty());
            facts.put("private.route.timber."+w+"."+a+"."+b,yes);
            s=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",2,facts),Set.of(NavigationCommand.SKILL),now);
            assertTrue(CoreAffordances.evaluate(s,now).contains(IntelligenceIntent.Goal.GATHER));
            var route=SpatialMissionPlanner.plan(s,intent,now,store);
            assertEquals(List.of(b),route.steps());
            assertEquals(IntelligenceIntent.Goal.GATHER,NavigationCommand.propose(s,intent,route,now).orElseThrow().goal());
            s=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",3,facts),Set.of(InventorySkills.TIMBER),now);
            assertEquals(SpatialMissionPlanner.Status.AT_TARGET,SpatialMissionPlanner.plan(s,intent,now,store).status());
        }
    }
    @Test void rememberedWorkshopAloneIsNotAProductiveCraftRoute()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        long now=5000;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),new WorldModel("vitia",1,Map.of("body.alive",present,"private.route.clear."+w+"."+a+"."+b+"."+now,present)),Set.of(),now);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.CRAFT);
        try(var store=new RouteStore(root.resolve("routes.db"))){
            store.rememberLandmark(new LandmarkMemory.Entry("vitia",w,SpatialGoalBinding.Place.WORKSHOP,c,100));
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(b,c),100,true,true),100);
            var result=SpatialMissionPlanner.plan(snapshot,intent,now,store);
            assertEquals(SpatialMissionPlanner.Status.TARGET_UNKNOWN,result.status());
            assertTrue(result.steps().isEmpty());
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
    private static BridgeContract.Snapshot foodSnapshot(UUID session,long revision,long now,String world,String origin,String... neighbors){
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        facts.put("body.alive",present);
        facts.put("body.food.ready",new WorldModel.Observation(WorldModel.Truth.ABSENT,now,3000));
        for(String neighbor:neighbors)facts.put("private.route.clear."+world+"."+origin+"."+neighbor+"."+now,present);
        return new BridgeContract.Snapshot(BridgeContract.VERSION,session,new WorldModel("vitia",revision,facts),Set.of(),now);
    }
    private static List<String> foodStep(RouteStore store,UUID session,long revision,long now,String world,String origin,String... neighbors)throws Exception{
        var snapshot=foodSnapshot(session,revision,now,world,origin,neighbors);
        var intent=IntelligenceIntent.survival(snapshot,now).orElseThrow();
        var decision=SpatialMissionPlanner.plan(snapshot,intent,now,store);
        assertEquals(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,decision.status());
        assertFalse(decision.rememberedTarget());
        return decision.steps();
    }
    @Test void foodExplorationBreaksPingPongEvenAfterCoreRestart()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64),d="e".repeat(64);
        var path=root.resolve("food.db");
        UUID session=UUID.randomUUID();
        try(var store=new RouteStore(path)){
            // C is more connected than A: the original degree-first ranking preferred A.
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(a,b),100,true,true),100);
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(b,c),100,true,true),100);
            store.observeTopology(new RouteRevalidation.Evidence("vitia",w,new RoutePlanner.Edge(c,d),100,true,true),100);
            assertEquals(List.of(b),foodStep(store,session,1,5000,w,a,b));
        }
        try(var store=new RouteStore(path)){
            // A was occupied, C was only observed as a usable route.
            assertEquals(List.of(c),foodStep(store,session,2,5100,w,b,a,c));
            // A safe return is still allowed from a dead end.
            assertEquals(List.of(b),foodStep(store,session,3,5200,w,c,b));
            // When all candidates were visited, prefer the oldest visit.
            assertEquals(List.of(a),foodStep(store,session,4,5300,w,b,a,c));
            // Deferred routes still take precedence over exploration preference.
            var memory=new RouteMemory(10);
            memory.failed(new RoutePlanner.Edge(a,b),5300);
            store.save("vitia",w,memory);
            assertEquals(List.of(c),foodStep(store,session,5,5400,w,b,a,c));
        }
    }
    @Test void darknessBreaksTiesButDoesNotPreventExploringNewCells()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        UUID session=UUID.randomUUID();
        try(var store=new RouteStore(root.resolve("dark.db"))){
            var first=foodSnapshot(session,1,5000,w,a,b,c);
            var facts=new HashMap<>(first.world().observations());
            facts.put("private.route.dark."+w+"."+a+"."+b,new WorldModel.Observation(WorldModel.Truth.PRESENT,5000,3000));
            var snapshot=new BridgeContract.Snapshot(first.protocol(),session,new WorldModel("vitia",1,facts),Set.of(),5000);
            assertEquals(List.of(c),SpatialMissionPlanner.plan(snapshot,IntelligenceIntent.survival(snapshot,5000).orElseThrow(),5000,store).steps());
            assertEquals(List.of(a),foodStep(store,session,2,5100,w,c,a));
            var next=foodSnapshot(session,3,5200,w,a,b,c);
            facts=new HashMap<>(next.world().observations());
            facts.put("private.route.dark."+w+"."+a+"."+b,new WorldModel.Observation(WorldModel.Truth.PRESENT,5200,3000));
            snapshot=new BridgeContract.Snapshot(next.protocol(),session,new WorldModel("vitia",3,facts),Set.of(),5200);
            assertEquals(List.of(b),SpatialMissionPlanner.plan(snapshot,IntelligenceIntent.survival(snapshot,5200).orElseThrow(),5200,store).steps());
        }
    }
    @Test void hungryBodyPrefersFreshFoodHintAndStillHonorsFailedEdge()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        long now=5000;
        var base=foodSnapshot(UUID.randomUUID(),1,now,w,a,b,c);
        var facts=new HashMap<>(base.world().observations());
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        facts.put("private.route.food."+w+"."+a+"."+c,present);
        var snapshot=new BridgeContract.Snapshot(1,base.session(),new WorldModel("vitia",1,facts),Set.of(),now);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.EAT);
        try(var store=new RouteStore(root.resolve("food-hint.db"))){
            assertEquals(List.of(c),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            // Enough wheat: a nearby crop must not prevent travel to crafting.
            facts.put("inventory.wheat3",present);
            snapshot=new BridgeContract.Snapshot(1,base.session(),new WorldModel("vitia",2,facts),Set.of(InventorySkills.HARVEST),now);
            assertEquals(List.of(c),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            var memory=new RouteMemory(10);
            memory.failed(new RoutePlanner.Edge(a,c),now);store.save("vitia",w,memory);
            facts.put("private.route.food."+w+"."+a+"."+b,present);
            snapshot=new BridgeContract.Snapshot(1,base.session(),new WorldModel("vitia",3,facts),Set.of(InventorySkills.HARVEST),now);
            assertEquals(List.of(b),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
        }
    }
    @Test void miningUsesVerifiedMouthApproachRatherThanGenericExploration()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64),c="d".repeat(64);
        long now=5000;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","inventory.iron_pickaxe","private.route.clear."+w+"."+a+"."+b+"."+now,
                "private.route.clear."+w+"."+a+"."+c+"."+now,"private.route.mine."+w+"."+a+"."+c))facts.put(key,present);
        var session=UUID.randomUUID();var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.MINE);
        try(var store=new RouteStore(root.resolve("mine-hint.db"))){
            var snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(),now);
            assertEquals(List.of(c),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            facts.put("private.route.mine."+w+"."+a+"."+b,present);
            var memory=new RouteMemory(10);memory.failed(new RoutePlanner.Edge(a,c),now);store.save("vitia",w,memory);
            snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",2,facts),Set.of(),now);
            assertEquals(List.of(b),SpatialMissionPlanner.plan(snapshot,intent,now,store).steps());
            facts.put("mining.wall.access",present);
            snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",3,facts),Set.of(InventorySkills.EXCAVATE),now);
            assertEquals(SpatialMissionPlanner.Status.AT_TARGET,SpatialMissionPlanner.plan(snapshot,intent,now,store).status());
        }
    }
    @Test void expeditionMiningRequiresSpecificFreshRouteAndYieldsSurvey()throws Exception{
        String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);long now=5000;
        var yes=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","inventory.food.reserve55","inventory.iron_pickaxe","inventory.pick.ready","inventory.torch6","inventory.free6",ExpeditionSafety.POLICY,ExpeditionSafety.fact(w,a,b),"private.route.clear."+w+"."+a+"."+b+"."+now,"private.place.MINE_ENTRANCE."+w+"."+a))facts.put(key,yes);
        var session=UUID.randomUUID();var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.MINE);
        try(var store=new RouteStore(root.resolve("mine-proof.db"))){
            var snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(NavigationCommand.SKILL),now);
            assertFalse(CoreAffordances.evaluate(snapshot,now).contains(IntelligenceIntent.Goal.MINE));
            assertTrue(SpatialMissionPlanner.plan(snapshot,intent,now,store).steps().isEmpty());
            facts.put("private.route.mine."+w+"."+a+"."+b,yes);
            snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",2,facts),Set.of(NavigationCommand.SKILL),now);
            var offers=CoreAffordances.evaluate(snapshot,now);
            assertTrue(offers.contains(IntelligenceIntent.Goal.MINE));
            assertFalse(offers.contains(IntelligenceIntent.Goal.EXPLORE));
            var command=NavigationCommand.propose(snapshot,intent,SpatialMissionPlanner.plan(snapshot,intent,now,store),now).orElseThrow();
            assertEquals(NavigationCommand.Admission.ACCEPT,command.admit(snapshot,intent,now,Set.of(),false));
            facts.remove("private.route.mine."+w+"."+a+"."+b);
            snapshot=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",2,facts),Set.of(NavigationCommand.SKILL),now);
            assertEquals(NavigationCommand.Admission.FORBIDDEN,command.admit(snapshot,intent,now,Set.of(),false));
        }
    }
}

