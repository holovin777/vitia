package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.PhysicalCapabilities.Kind.*;
import static com.holovin.vitia.PhysicalCapabilities.Reason.*;

class PhysicalCapabilitiesTest {
    @TempDir Path dir;

    private PhysicalCapabilities production(boolean wood,boolean harvest,boolean transfer){
        return PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(17,20,45,22,
                wood,harvest,transfer,false,LOW_RESERVE));
    }

    @Test void healthySettledBodyCanWorkBelowSurveyAndGradingReserve(){
        // Counts alone never authorize an edit. Simulate independent stand checks.
        assertEquals(Set.of(GoalInbox.Intent.GATHER,GoalInbox.Intent.MAINTAIN),
            production(true,true,true).offers());
        assertEquals(Set.of(GoalInbox.Intent.MAINTAIN),production(false,true,false).offers());
        assertEquals(Set.of(GoalInbox.Intent.MAINTAIN),production(false,false,true).offers());
        assertEquals(Set.of(GoalInbox.Intent.GATHER),production(true,false,false).offers());
        assertEquals(LOW_RESERVE,production(true,true,true).reason(EXPLORE));
        assertEquals(NO_FOOD_SOURCE,production(true,true,true).reason(EAT));
    }
    @Test void healthyRetreatDoesNotRequireExpeditionReserve(){
        assertTrue(WanderController.coreTravelSuppliesReady(20,20,20,5,false,true));
        assertFalse(WanderController.coreTravelSuppliesReady(20,20,20,5,false,false));
        assertFalse(WanderController.coreTravelSuppliesReady(15,20,20,5,false,true));
        assertFalse(WanderController.coreTravelSuppliesReady(20,15,20,5,false,true));
        assertFalse(WanderController.coreTravelSuppliesReady(20,20,15,5,false,true));
    }
    @Test void foodRouteCanEndAtTheSameReachAsTheLiveHarvestProbe(){
        assertTrue(WanderController.coreWheatStandReach(0,64,0,2,64,0));
        assertTrue(WanderController.coreWheatStandReach(0,64,0,0,63,-3));
        // Candidate envelope; the live four-block ray still rejects obstructed or distant crops.
        assertTrue(WanderController.coreWheatStandReach(0,64,0,4,64,0));
        assertTrue(WanderController.coreWheatStandReach(0,64,0,0,62,0));
        assertFalse(WanderController.coreWheatStandReach(0,64,0,5,64,0));
        assertFalse(WanderController.coreWheatStandReach(0,64,0,0,61,0));
    }
    @Test void fullHungerBarDoesNotBlockReserveProvisioning(){
        // Production report: health 20, food 19.5, 20 carried nutrition,
        // 22 occupied slots. Only a genuine food operation may be offered.
        var stocked=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
                19.5,20,20,22,false,false,false,false,LOW_RESERVE,READY));
        assertEquals(Set.of(GoalInbox.Intent.EAT),stocked.offers());
        assertEquals(LOW_RESERVE,stocked.reason(GATHER));
        assertEquals(LOW_RESERVE,stocked.reason(EXPLORE));
        var crops=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
                16.7,20,25,22,false,true,false,false,LOW_RESERVE,READY));
        assertEquals(Set.of(GoalInbox.Intent.EAT,GoalInbox.Intent.MAINTAIN),crops.offers());
        assertEquals(READY,crops.reason(FARMING));
        var blocked=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
                19.5,20,20,22,false,false,false,false,LOW_RESERVE,NO_VERIFIED_ROUTE));
        assertTrue(blocked.offers().isEmpty());
        assertEquals(NO_VERIFIED_ROUTE,blocked.reason(EAT));
        assertFalse(PhysicalCapabilities.provisioning(8,20,20));
        assertFalse(PhysicalCapabilities.provisioning(19.5,13,20));
        assertFalse(PhysicalCapabilities.provisioning(19.5,20,60));
    }
    @Test void healthyReserveOrderUsesFreshMailboxAndMeasuredNutrition()throws Exception{
        for(String marker:List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        var inbox=new GoalInbox(dir);
        planner.attachGoalInbox(inbox);
        inbox.poll();
        var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
            19.5,20,20,22,false,false,false,false,LOW_RESERVE,READY));
        planner.beginTick();
        assertNull(planner.physicalOrder(sample,19.5,20));
        planner.endTick();inbox.poll();
        assertEquals("EAT",inbox.capabilitiesStatus());
        Files.writeString(dir.resolve("ack.txt"),"13");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t13\t"+System.currentTimeMillis()+"\tEAT\n");
        inbox.poll();
        assertNull(inbox.eligible(true,false,19.5,20,true)); // legacy unchanged
        assertNull(planner.physicalOrder(sample,8,20));
        assertNull(planner.physicalOrder(sample,19.5,13));
        var unavailable=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
            19.5,20,20,22,false,false,false,false,LOW_RESERVE,NO_VERIFIED_ROUTE));
        assertNull(planner.physicalOrder(unavailable,19.5,20));
        var request=planner.physicalOrder(sample,19.5,20);
        assertNotNull(request);
        assertTrue(planner.authorized(request));
        // Inspection, a wheat cut or a full stomach alone is not reserve gain.
        assertFalse(PhysicalCapabilities.completed(request.intent(),0,true,4,0));
        assertTrue(planner.authorized(request));
        assertTrue(PhysicalCapabilities.completed(request.intent(),0,true,0,40));
        planner.completeOrder(request,true,0,40,0);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEAT\tHANDLED\t0.0\t40\n"));
        assertFalse(planner.authorized(request));
    }
    @Test void observedResourcesWithoutPhysicalAccessNeverAuthorizeWork(){
        var p=production(false,false,false);
        assertTrue(p.offers().isEmpty());
        assertEquals(NO_REACHABLE_TREE,p.reason(GATHER));
        assertEquals(NO_REACHABLE_CROP,p.reason(FARMING));
        assertEquals(NO_TRANSFER,p.reason(STORAGE));
        assertEquals(NO_VERIFIED_JOB,p.reason(MAINTAIN));
        for(var kind:PhysicalCapabilities.Kind.values())assertNotNull(p.reason(kind));
    }
    @Test void pressureAllowsOnlyVerifiedUnloadWithoutGatherOrHarvest(){
        var p=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(17,20,45,27,true,true,true,false,READY));
        assertEquals(INVENTORY_FULL,p.reason(GATHER));
        assertEquals(INVENTORY_FULL,p.reason(FARMING));
        assertEquals(Set.of(GoalInbox.Intent.MAINTAIN),p.offers());
        assertTrue(PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
            17,10,75,22,true,true,true,true,READY)).offers().isEmpty());
    }
    @Test void futureProbesStayOutOfV1AndOptionalSnapshotHasNoLocations()throws Exception{
        for(String marker:List.of("enabled","goals-enabled","director-enabled","capabilities-v2-enabled"))
            Files.createFile(dir.resolve(marker));
        var inbox=new GoalInbox(dir);
        var p=production(true,true,true).future(true,true,true,true);
        inbox.capabilities(p.offers(),p);inbox.poll();
        assertTrue(Files.readString(dir.resolve("affordances.tsv"))
                .matches("VITIA-AFFORDANCES\\t1\\t[0-9]+\\tGATHER,MAINTAIN\\n"));
        var line=Files.readString(dir.resolve("capabilities-v2.tsv"));
        assertTrue(line.matches("VITIA-CAPABILITIES\\t2\\t[0-9]+\\tGATHER,MAINTAIN\\t[A-Z_=,]+\\n"));
        for(var kind:List.of(MINING,BUILDING,FARMING,STORAGE,CRAFTING,TRANSPORT)){
            assertTrue(line.contains(kind+"="+p.reason(kind)));
            assertThrows(IllegalArgumentException.class,()->GoalInbox.parse("VITIA-GOAL\t1\t1\t1\t"+kind+"\n"));
        }
    }
    @Test void incrementalSearchReachesPastTwelveAndStopsAtBound(){
        var search=new DirectorFrontier.Survey<Integer>(0);
        var route=search.advance(n->List.of(n+1),n->n==21);
        assertEquals(21,route.size());
        assertEquals(21,route.getLast());
        var far=new DirectorFrontier.Survey<Integer>(0);
        assertTrue(far.advance(n->List.of(n+1),n->n==25).isEmpty());
        assertTrue(far.finished());
    }
    @Test void changedEdgeInvalidatesEntireCachedRouteBeforeDeparture(){
        var path=List.of(1,2,3,4);
        assertTrue(DirectorFrontier.revalidate(0,path,(a,b)->b==a+1));
        assertFalse(DirectorFrontier.revalidate(0,path,(a,b)->b!=3));
        assertFalse(DirectorFrontier.revalidate(0,List.of(),(a,b)->true));
    }
    @Test void productionOfferCanReceiveAndCompleteRealMailboxOrder()throws Exception{
        for(String marker:List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        var inbox=new GoalInbox(dir);
        planner.attachGoalInbox(inbox);
        inbox.poll();
        planner.beginTick();
        assertNull(planner.physicalOrder(production(false,true,true),16.4,20));
        planner.endTick();inbox.poll();
        assertEquals("MAINTAIN",inbox.capabilitiesStatus());
        Files.writeString(dir.resolve("ack.txt"),"12");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t12\t"+System.currentTimeMillis()+"\tMAINTAIN\n");
        inbox.poll();
        var request=planner.physicalOrder(production(false,true,true),16.4,20);
        assertTrue(planner.authorized(request));
        assertFalse(PhysicalCapabilities.completed(request.intent(),0,false,0,0));
        assertTrue(planner.authorized(request));
        planner.completeOrder(request,true,0,15,0);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tMAINTAIN\tHANDLED\t0.0\t15\t0\n"));
        assertFalse(planner.authorized(request));
    }
    @Test void exhaustedOrBlockedSurveyIsBoundedAcrossTicks(){
        var search=new DirectorFrontier.Survey<Integer>(0);
        var checks=new AtomicInteger();
        while(!search.finished()){
            int before=checks.get();
            assertTrue(search.advance(n->{checks.incrementAndGet();return List.of(n*2+1,n*2+2);},n->false).isEmpty());
            assertTrue(checks.get()-before<=DirectorFrontier.Survey.SLICE);
            assertTrue(checks.get()<=DirectorFrontier.Survey.CELLS);
        }
        var blocked=new DirectorFrontier.Survey<Integer>(0);
        assertTrue(blocked.advance(n->n==3?List.of():List.of(n+1),n->n==4).isEmpty());
        var p=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(17,20,70,22,
            true,false,false,false,NO_REVERSIBLE_FRONTIER));
        assertEquals(Set.of(GoalInbox.Intent.GATHER),p.offers());
    }
    @Test void expiredLocalReturnCannotOverrideSafety(){
        assertTrue(PhysicalCapabilities.releaseIdleReturn(true,true,true,true));
        assertFalse(PhysicalCapabilities.releaseIdleReturn(false,true,true,true));
        assertFalse(PhysicalCapabilities.releaseIdleReturn(true,false,true,true));
        assertFalse(PhysicalCapabilities.releaseIdleReturn(true,true,false,true));
        assertFalse(PhysicalCapabilities.releaseIdleReturn(true,true,true,false));
        assertTrue(PhysicalCapabilities.ordinaryDryStand(false,0,2));
        assertFalse(PhysicalCapabilities.ordinaryDryStand(true,0,2));
        assertFalse(PhysicalCapabilities.ordinaryDryStand(false,-3,2));
        assertFalse(PhysicalCapabilities.ordinaryDryStand(false,0,0));
    }
    @Test void walkingAndToolSwingsAreNotSuccessfulOutcomes(){
        for(var intent:List.of(GoalInbox.Intent.EAT,GoalInbox.Intent.GATHER,GoalInbox.Intent.MAINTAIN,GoalInbox.Intent.EXPLORE))
            assertFalse(PhysicalCapabilities.completed(intent,0,false,0,0));
        assertFalse(PhysicalCapabilities.completed(GoalInbox.Intent.GATHER,0,true,0,5));
        assertTrue(PhysicalCapabilities.completed(GoalInbox.Intent.GATHER,1,false,0,0));
        assertTrue(PhysicalCapabilities.completed(GoalInbox.Intent.MAINTAIN,0,true,0,0));
        assertFalse(PhysicalCapabilities.completed(GoalInbox.Intent.EXPLORE,1,true,1,1));
    }

    @Test void miningRequiresExplicitVerifiedOffer(){
        var sample=new PhysicalCapabilities(NEEDS_CONTRACT).future(true,false,false,false);
        assertFalse(sample.offers().contains(GoalInbox.Intent.MINE));
        assertTrue(sample.mining(READY).offers().contains(GoalInbox.Intent.MINE));
        assertFalse(sample.mining(NO_MINE_WORK).offers().contains(GoalInbox.Intent.MINE));
    }

    @Test void standaloneContractsRequireSeparateOffers(){
        var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(20,20,65,22,false,false,true,false,NO_VERIFIED_ROUTE));
        assertFalse(sample.offers().contains(GoalInbox.Intent.STORE));
        var offers=sample.work(READY,READY,true).offers();
        assertTrue(offers.containsAll(java.util.Set.of(GoalInbox.Intent.BUILD,GoalInbox.Intent.CRAFT,GoalInbox.Intent.STORE)));
        assertFalse(offers.contains(GoalInbox.Intent.MAINTAIN));
        assertFalse(sample.work(NO_BUILD_WORK,NO_RECIPE,false).offers().contains(GoalInbox.Intent.BUILD));
        assertFalse(sample.offers().contains(GoalInbox.Intent.CRAFT));
        assertFalse(sample.offers().contains(GoalInbox.Intent.STORE));
    }


    @Test void reserveOfferNeedsPhysicalFoodStepOrTargetNotGenericNavigation(){
        long now=1000;
        var facts=new java.util.HashMap<String,com.holovin.vitia.runtime.WorldModel.Observation>();
        for(String key:java.util.List.of("body.alive","body.health.ready","body.food.ready","inventory.bread","world.daylight"))
            facts.put(key,new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,now,3000));
        for(String key:java.util.List.of("inventory.food.reserve30","world.storm","inventory.wheat3"))
            facts.put(key,new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,now,3000));
        var s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,java.util.UUID.randomUUID(),
            new com.holovin.vitia.runtime.WorldModel("vitia",1,facts),Set.of(com.holovin.vitia.runtime.NavigationCommand.SKILL),now);
        assertFalse(PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers().contains(GoalInbox.Intent.EAT));
        assertFalse(PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers().contains(GoalInbox.Intent.EXPLORE));
        facts.put("farm.wheat.reachable",new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,now,3000));
        s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,s.session(),new com.holovin.vitia.runtime.WorldModel("vitia",2,facts),Set.of(com.holovin.vitia.runtime.InventorySkills.HARVEST),now);
        assertTrue(PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers().contains(GoalInbox.Intent.EAT));
    }
    @Test void mineApproachAndPlantingAreWorkOffersButGenericStorageIsNot(){
        long now=1000;
        String edge="a".repeat(64)+"."+"b".repeat(64)+"."+"c".repeat(64);
        var present=new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,now,3000);
        var facts=new java.util.HashMap<String,com.holovin.vitia.runtime.WorldModel.Observation>();
        for(String key:java.util.List.of("body.alive","body.health.ready","body.food.ready","inventory.food.reserve30","inventory.iron_pickaxe","inventory.free6","private.route.clear."+edge+"."+now))facts.put(key,present);
        var session=java.util.UUID.randomUUID();
        var skills=Set.of(com.holovin.vitia.runtime.NavigationCommand.SKILL,com.holovin.vitia.runtime.InventorySkills.PLANT,com.holovin.vitia.runtime.InventorySkills.STOW);
        var s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,session,new com.holovin.vitia.runtime.WorldModel("vitia",1,facts),skills,now);
        assertFalse(PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers().contains(GoalInbox.Intent.MINE));
        facts.put("private.route.mine."+edge,present);
        s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,session,new com.holovin.vitia.runtime.WorldModel("vitia",2,facts),skills,now);
        var offers=PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers();
        assertTrue(offers.containsAll(Set.of(GoalInbox.Intent.MINE,GoalInbox.Intent.MAINTAIN)));
        assertFalse(offers.contains(GoalInbox.Intent.STORE));
        facts.put("inventory.food.reserve30",new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,now,3000));
        s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,session,new com.holovin.vitia.runtime.WorldModel("vitia",3,facts),skills,now);
        assertFalse(PhysicalCapabilities.core(s,now,NO_VERIFIED_JOB).offers().contains(GoalInbox.Intent.MINE));
    }
}
