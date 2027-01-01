package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class GoalInboxTest {
    @TempDir Path dir;
    @Test void optInEligibilityAndResultSurviveRestart()throws Exception{
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEAT\n");
        var inbox=new GoalInbox(dir);
        Files.createFile(dir.resolve("enabled"));inbox.poll();
        assertNull(inbox.eligible(true,false,10,20,true));
        Files.createFile(dir.resolve("goals-enabled"));inbox.poll();
        assertNull(inbox.eligible(true,true,10,20,true));
        assertNull(inbox.eligible(true,false,7,20,true));
        assertNull(inbox.eligible(true,false,10,12,true));
        assertNull(inbox.eligible(true,false,10,20,false));
        var request=inbox.eligible(true,false,10,20,true);
        assertNotNull(request);
        inbox.finish(request,"HANDLED",2,3);inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tHANDLED\t2.0\t3\n"));
        var restarted=new GoalInbox(dir);restarted.poll();
        assertNull(restarted.eligible(true,false,10,20,true));
    }
    @Test void expiredAndUnsupportedDoNotAuthorizeActions()throws Exception{
        Files.createFile(dir.resolve("enabled"));Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        var inbox=new GoalInbox(dir);
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t39\t"+(System.currentTimeMillis()-65000)+"\tEAT\n");
        inbox.poll();inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tEXPIRED\t"));
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tEXPLORE\n");
        inbox.poll();inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tUNSUPPORTED\t"));
        assertNull(inbox.eligible(true,false,10,20,true));
    }
    @Test void surveyRequiresDirectorAndSafeBodyAndUsesLegacyFeedback()throws Exception{
        Files.createFile(dir.resolve("enabled"));Files.createFile(dir.resolve("goals-enabled"));
        Files.createFile(dir.resolve("director-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tEXPLORE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        assertNull(inbox.eligible(true,true,20,20,false));
        assertNull(inbox.eligible(true,false,15,20,false));
        assertNull(inbox.eligible(true,false,20,13,false));
        assertNull(inbox.eligible(true,false,20,20,true));
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        planner.attachGoalInbox(inbox);
        planner.beginTick();
        assertNull(planner.explorationOffer(false,20,20));
        planner.endTick();assertEquals("-",inbox.capabilitiesStatus());
        planner.beginTick();
        var request=planner.explorationOffer(true,20,20);
        assertNotNull(request);planner.endTick();
        assertEquals("EXPLORE",inbox.capabilitiesStatus());
        planner.beginTick();planner.endTick();
        assertEquals("-",inbox.capabilitiesStatus(),"early return withdraws a previous offer");
        planner.explorationResult(request,true);inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEXPLORE\tHANDLED\t0.0\t0\n"));
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).startsWith("VITIA-GOAL-RESULT\t1\t"));
    }
    @Test void completedLegacyRequestDoesNotLeaveMailboxDisabledAfterUpgrade()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        Path marker=Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        long issued=System.currentTimeMillis();
        Path requestFile=dir.resolve("goal.tsv"),resultFile=dir.resolve("goal-result.tsv");
        Files.writeString(requestFile,"VITIA-GOAL\t1\t40\t"+issued+"\tOBSERVE\n");
        var inbox=new GoalInbox(dir);
        inbox.poll();inbox.poll();
        assertEquals("UNSUPPORTED",inbox.status());
        String result=Files.readString(resultFile);
        Files.delete(marker);inbox.poll();
        assertEquals("DISABLED",inbox.status());
        Files.createFile(marker);inbox.poll();
        assertEquals("WAITING",inbox.status());
        assertEquals(result,Files.readString(resultFile));
        assertNull(inbox.eligible(true,false,20,20,false));
        // A new supported request can still be handled after the old result.
        Files.writeString(dir.resolve("ack.txt"),"41\n");
        Files.writeString(requestFile,"VITIA-GOAL\t1\t41\t"+System.currentTimeMillis()+"\tGATHER\n");
        inbox.poll();assertEquals("PENDING",inbox.status());
        assertNotNull(inbox.eligible(true,false,20,20,false));
    }
    @Test void finishedFeedbackDoesNotMaskDisabledMarker()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        Path marker=Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tEAT\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var request=inbox.eligible(true,false,10,20,true);
        assertNotNull(request);
        inbox.finish(request,"HANDLED",1,2);
        Files.delete(marker);inbox.poll();
        assertEquals("DISABLED",inbox.status());
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tHANDLED\t"));
        assertNull(inbox.eligible(true,false,10,20,true));
    }
    @Test void physicalWorkRequiresDirectorEvenWithHealthyTimberAndFreshRequest()throws Exception{
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.createFile(dir.resolve("enabled"));
        Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tGATHER\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        planner.attachGoalInbox(inbox);
        var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
            20,20,80,20,true,false,false,false,PhysicalCapabilities.Reason.NO_REVERSIBLE_FRONTIER,PhysicalCapabilities.Reason.READY));
        planner.beginTick();
        assertNull(planner.physicalOrder(sample,20,20));
        planner.endTick();inbox.poll();
        assertEquals("-",inbox.capabilitiesStatus());
        Files.createFile(dir.resolve("director-enabled"));inbox.poll();
        assertNull(planner.physicalOrder(sample,12,20));
        assertNull(planner.physicalOrder(sample,20,12));
        var order=planner.physicalOrder(sample,20,20);
        assertNotNull(order);
        assertTrue(planner.authorized(order));
        planner.completeOrder(order,true,0,0,4);inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tGATHER\tHANDLED\t0.0\t0\t4\n"));
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).startsWith("VITIA-GOAL-RESULT\t2\t"));
        assertNull(planner.physicalOrder(sample,20,20));
    }

    @Test void directorRequiresAllMarkersAndIsReversible()throws Exception{
        Files.createFile(dir.resolve("director-enabled"));
        var inbox=new GoalInbox(dir);
        inbox.poll();assertFalse(inbox.directorEnabled());
        Files.createFile(dir.resolve("enabled"));
        inbox.poll();assertFalse(inbox.directorEnabled());
        Files.createFile(dir.resolve("goals-enabled"));
        inbox.poll();assertTrue(inbox.directorEnabled());
        Files.delete(dir.resolve("director-enabled"));
        inbox.poll();assertFalse(inbox.directorEnabled());
        Files.createFile(dir.resolve("director-enabled"));
        Files.delete(dir.resolve("goals-enabled"));
        inbox.poll();assertFalse(inbox.directorEnabled());
    }

    @Test void availableMaintenanceWithoutRequestNeverStartsWork()throws Exception{
        for(String marker:java.util.Set.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        var inbox=new GoalInbox(dir);inbox.poll();
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        planner.attachGoalInbox(inbox);
        var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
            20,20,80,20,false,false,false,true,PhysicalCapabilities.Reason.NO_REVERSIBLE_FRONTIER,PhysicalCapabilities.Reason.READY));
        planner.beginTick();
        assertNull(planner.physicalOrder(sample,20,20));
        planner.endTick();inbox.poll();
        assertEquals("MAINTAIN",inbox.capabilitiesStatus());
        assertFalse(Files.exists(dir.resolve("goal-result.tsv")));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tMAINTAIN\n");
        inbox.poll();
        var order=planner.physicalOrder(sample,20,20);
        assertNotNull(order);
        Files.delete(dir.resolve("director-enabled"));inbox.poll();
        assertFalse(planner.authorized(order));
        assertNull(planner.physicalOrder(sample,20,20));
        assertFalse(Files.exists(dir.resolve("goal-result.tsv")));
    }

    @Test void miningLeaseAndMeasuredResultSurviveRestart()throws Exception{
        for(String marker:java.util.Set.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        long issued=System.currentTimeMillis()-30_000;
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+issued+"\tMINE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        assertNull(inbox.eligible(true,false,20,20,false));
        assertNull(inbox.eligiblePhysical(java.util.Set.of(),20,20));
        var request=inbox.eligiblePhysical(java.util.Set.of(GoalInbox.Intent.MINE),20,20);
        assertNotNull(request);
        inbox.finishMine(request,8);inbox.poll();
        assertEquals("VITIA-GOAL-RESULT\t3\t40\t"+issued+"\tMINE\tHANDLED\t0.0\t0\t8\n",Files.readString(dir.resolve("goal-result.tsv")));
        var restarted=new GoalInbox(dir);restarted.poll();
        assertNull(restarted.eligiblePhysical(java.util.Set.of(GoalInbox.Intent.MINE),20,20));
    }

    @Test void standaloneWorkRequiresDirectorAndReportsMeasuredUnits()throws Exception{
        for(String marker:java.util.Set.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        long issued=System.currentTimeMillis()-20_000;
        long cursor=40;
        for(var intent:java.util.List.of(GoalInbox.Intent.BUILD,GoalInbox.Intent.CRAFT,GoalInbox.Intent.STORE)){
            Files.writeString(dir.resolve("ack.txt"),cursor+"\n");
            Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t"+cursor+"\t"+issued+"\t"+intent+"\n");
            var inbox=new GoalInbox(dir);inbox.poll();
            assertNull(inbox.eligible(true,false,20,20,false));
            assertNull(inbox.eligiblePhysical(java.util.Set.of(),20,20));
            assertNull(inbox.eligiblePhysical(java.util.Set.of(intent),10,20));
            var request=inbox.eligiblePhysical(java.util.Set.of(intent),20,20);
            assertNotNull(request);
            int units=intent==GoalInbox.Intent.STORE?0:2;
            inbox.finishWork(request,units);inbox.poll();
            assertEquals("VITIA-GOAL-RESULT\t4\t"+cursor+"\t"+issued+"\t"+intent+"\t"+(units>0?"HANDLED":"PROBED")+"\t0.0\t0\t"+units+"\n",Files.readString(dir.resolve("goal-result.tsv")));
            var restarted=new GoalInbox(dir);restarted.poll();
            assertNull(restarted.eligiblePhysical(java.util.Set.of(intent),20,20));
            cursor++;
        }
    }

    @Test void coreAffordancePacketContainsOnlyExecutableWorkDomains()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        Files.createFile(dir.resolve("capabilities-v2-enabled"));
        long now=System.currentTimeMillis();
        var alive=new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.PRESENT,now,3000);
        var hungry=new com.holovin.vitia.runtime.WorldModel.Observation(com.holovin.vitia.runtime.WorldModel.Truth.ABSENT,now,3000);
        String edge="a".repeat(64)+"."+"b".repeat(64)+"."+"c".repeat(64);
        var world=new com.holovin.vitia.runtime.WorldModel("vitia",1,java.util.Map.of("body.alive",alive,"body.food.ready",hungry,"private.route.clear."+edge+"."+now,alive,"private.route.food."+edge,alive));
        var s=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,java.util.UUID.randomUUID(),world,
            java.util.Set.of(com.holovin.vitia.runtime.NavigationCommand.SKILL),now);
        var capabilities=PhysicalCapabilities.core(s,now,PhysicalCapabilities.Reason.NO_VERIFIED_JOB);
        assertEquals(java.util.Set.of(GoalInbox.Intent.EAT),capabilities.offers());
        var inbox=new GoalInbox(dir);
        inbox.capabilities(capabilities.offers(),capabilities);inbox.poll();
        assertTrue(Files.readString(dir.resolve("affordances.tsv")).endsWith("\tEAT\n"));
        assertTrue(inbox.physicalStatus().contains("EAT=READY"));
        assertTrue(Files.readString(dir.resolve("capabilities-v2.tsv")).contains("EAT=READY"));
        assertFalse(Files.readString(dir.resolve("affordances.tsv")).contains("OBSERVE"));
        assertTrue(PhysicalCapabilities.core(s,now+3000,PhysicalCapabilities.Reason.CONTROLLER_BUSY).offers().isEmpty());
        var healthy=new com.holovin.vitia.runtime.WorldModel("vitia",2,java.util.Map.of("body.alive",alive,"body.food.ready",alive,"body.health.ready",alive,"inventory.food.reserve30",alive));
        var healthySnapshot=new com.holovin.vitia.runtime.BridgeContract.Snapshot(1,java.util.UUID.randomUUID(),healthy,java.util.Set.of(com.holovin.vitia.runtime.NavigationCommand.SKILL),now);
        assertEquals(java.util.Set.of(GoalInbox.Intent.EXPLORE),PhysicalCapabilities.core(healthySnapshot,now,PhysicalCapabilities.Reason.NO_VERIFIED_JOB).offers());
    }

    @Test void verifiedCoreFoodClosesOnlyTheBoundRequestOnce()throws Exception{
        for(String marker:java.util.List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEAT\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var request=inbox.pendingFood();assertNotNull(request);
        inbox.measuredFood(request,0,0);assertEquals(request,inbox.pendingFood());
        inbox.measuredFood(new GoalInbox.Request(39,now,GoalInbox.Intent.EAT),0,5);
        assertEquals(request,inbox.pendingFood());
        inbox.measuredFood(request,0,5);
        inbox.measuredFood(request,5,-5);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEAT\tHANDLED\t0.0\t5\n"));
        assertNull(inbox.pendingFood());
        var restarted=new GoalInbox(dir);restarted.poll();assertNull(restarted.pendingFood());
    }
    @Test void verifiedCoreMiningClosesOnlyMatchedGoalNotEngineeringOrRefusal()throws Exception{
        for(String marker:java.util.List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tMINE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        assertNull(inbox.pendingCoreWork("mining.excavate"));
        var request=inbox.pendingCoreWork("resource.mine");assertNotNull(request);
        inbox.measuredCoreWork(request,"resource.mine",false);
        inbox.measuredCoreWork(request,"mining.excavate",true);
        inbox.measuredCoreWork(new GoalInbox.Request(39,now,GoalInbox.Intent.MINE),"resource.mine",true);
        assertTrue(inbox.isPending(request));
        inbox.measuredCoreWork(request,"resource.mine",true);
        inbox.measuredCoreWork(request,"resource.mine",true);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tMINE\tHANDLED\t0.0\t0\t1\n"));
        assertNull(inbox.pendingCoreWork("resource.mine"));
    }
    @Test void interruptedSurveyCreditsOnlyPreviouslyVerifiedStep()throws Exception{
        for(String marker:java.util.List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEXPLORE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        inbox.measuredCoreArrival(40,now,java.util.UUID.randomUUID(),false,now);
        assertTrue(inbox.navigationIntent(now).isPresent());
        inbox.measuredCoreArrival(40,now,java.util.UUID.randomUUID(),true,now);
        inbox.measuredCoreArrival(40,now,java.util.UUID.randomUUID(),false,now);
        assertTrue(inbox.navigationIntent(now).isEmpty());
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEXPLORE\tHANDLED\t0.0\t0\n"));
    }
    @Test void surveySoftDeadlineDoesNotExtendAuthorization()throws Exception{
        for(String marker:java.util.List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEXPLORE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        inbox.measuredCoreArrival(40,now,java.util.UUID.randomUUID(),true,now+GoalInbox.EXPLORE_SOFT_LIMIT);
        assertTrue(inbox.navigationIntent(now+GoalInbox.EXPLORE_SOFT_LIMIT).isEmpty());
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tHANDLED\t"));
    }
    @Test void verifiedExplorationArrivalRequiresExactCursorAndIssueTime()throws Exception{
        for(String marker:java.util.List.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEXPLORE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var id=java.util.UUID.randomUUID();
        inbox.measuredCoreArrival(40,now,id,false,now);
        inbox.measuredCoreArrival(39,now,id,true,now);
        inbox.measuredCoreArrival(40,now-1,id,true,now);
        assertTrue(inbox.navigationIntent(now).isPresent());
        inbox.measuredCoreArrival(40,now,id,true,now);
        inbox.measuredCoreArrival(40,now,id,true,now); // duplicate must not advance the batch
        inbox.poll();
        assertFalse(Files.exists(dir.resolve("goal-result.tsv")));
        assertTrue(inbox.explorationStatus(now).startsWith("1/4"));
        assertEquals(com.holovin.vitia.runtime.IntelligenceIntent.MailboxState.ACTIVE,
            com.holovin.vitia.runtime.IntelligenceIntent.inspect(dir.resolve("goal.tsv"),now).state());
        for(int step=1;step<GoalInbox.EXPLORE_STEPS;step++){
            assertTrue(inbox.navigationIntent(now).isPresent());
            inbox.measuredCoreArrival(40,now,java.util.UUID.randomUUID(),true,now);
        }
        assertTrue(inbox.navigationIntent(now).isEmpty());
        inbox.poll();
        assertEquals(com.holovin.vitia.runtime.IntelligenceIntent.MailboxState.COMPLETED,
            com.holovin.vitia.runtime.IntelligenceIntent.inspect(dir.resolve("goal.tsv"),now).state());
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEXPLORE\tHANDLED\t0.0\t0\n"));
    }
    @Test void exhaustedMineCanYieldWithoutInventingResourceGain()throws Exception{
        for(String marker:java.util.Set.of("enabled","goals-enabled","director-enabled"))Files.createFile(dir.resolve(marker));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        long issued=System.currentTimeMillis()-10_000;
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+issued+"\tMINE\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        assertFalse(inbox.completeMiningProbe(issued-1));
        assertFalse(inbox.completeMiningProbe(System.currentTimeMillis()-4000));
        assertTrue(inbox.completeMiningProbe(System.currentTimeMillis()));
        assertFalse(inbox.completeMiningProbe(System.currentTimeMillis()));
        inbox.poll();
        assertEquals("VITIA-GOAL-RESULT\t3\t40\t"+issued+"\tMINE\tPROBED\t0.0\t0\t0\n",
            Files.readString(dir.resolve("goal-result.tsv")));
    }
}
