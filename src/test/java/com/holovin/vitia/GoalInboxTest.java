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
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t39\t"+(System.currentTimeMillis()-20000)+"\tEAT\n");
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
    @Test void plannerBiasOnlyTouchesEligibleFoodCandidate()throws Exception{
        Files.createFile(dir.resolve("enabled"));Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tEAT\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        var baseline=rank(planner,10,20,6000);
        planner.attachGoalInbox(inbox);
        var biased=rank(planner,10,20,6000);
        assertEquals(baseline.size(),biased.size());
        for(var candidate:baseline){
            double score=biased.stream().filter(c->c.goal()==candidate.goal()).findFirst().orElseThrow().score();
            assertEquals(candidate.score()+(candidate.goal()==LifePlanner.Goal.FARM?8:0),score,1e-9);
        }
        assertTrue(planner.intelligenceProbe(LifePlanner.Goal.FARM));
        assertEquals(rank(planner,7,20,6000),rankWithoutHint(7,20,6000));
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.FARM));
        assertEquals(rank(planner,10,20,14000),rankWithoutHint(10,20,14000));
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.FARM));
    }
    private java.util.List<LifePlanner.Candidate> rankWithoutHint(double food,double health,long time){
        return rank(new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger()),food,health,time);
    }
    private static java.util.List<LifePlanner.Candidate> rank(LifePlanner planner,double food,double health,long time){
        return planner.rank(food,health,0,true,true,false,false,false,false,time,
            false,false,false,false,false,false,false,0,0,false,false,false,0,0);
    }
    @Test void healthyTimberAffordanceAndExtendedFeedback()throws Exception{
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.createFile(dir.resolve("enabled"));
        var inbox=new GoalInbox(dir);
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        planner.attachGoalInbox(inbox);
        var initial=planner.rank(20,20,100,true,true,true,false,false,false,6000,
            false,false,false,false,false,false,false,0,0,false,false,false,0,0);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("affordances.tsv")).endsWith("\tGATHER\n"));
        assertNull(inbox.eligible(true,false,20,20,false));
        Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tGATHER\n");
        inbox.poll();
        var biased=planner.rank(20,20,100,true,true,true,false,false,false,6000,
            false,false,false,false,false,false,false,0,0,false,false,false,0,0);
        assertEquals(initial.stream().filter(c->c.goal()==LifePlanner.Goal.WOOD).findFirst().orElseThrow().score()+8,
            biased.stream().filter(c->c.goal()==LifePlanner.Goal.WOOD).findFirst().orElseThrow().score());
        assertTrue(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        assertTrue(planner.intelligenceWoodProbe());
        planner.intelligenceResult(true,0,0,4);inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tGATHER\tHANDLED\t0.0\t0\t4\n"));
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).startsWith("VITIA-GOAL-RESULT\t2\t"));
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

    @Test void directorPromotesGatherWithoutChangingProtectedSlotsOrScores()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tGATHER\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        planner.attachGoalInbox(inbox);
        var baseline=healthyRank(planner,20,20,6000,100);
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        assertEquals("-",inbox.capabilitiesStatus());
        Files.createFile(dir.resolve("director-enabled"));inbox.poll();
        var directed=healthyRank(planner,20,20,6000,100);
        assertEquals("GATHER,MAINTAIN",inbox.capabilitiesStatus());
        assertTrue(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        assertEquals(baseline.size(),directed.size());
        assertEquals(new java.util.HashSet<>(baseline),new java.util.HashSet<>(directed));
        int expansionIndex=java.util.stream.IntStream.range(0,baseline.size())
                .filter(i->baseline.get(i).goal()==LifePlanner.Goal.EXPAND).findFirst().orElseThrow();
        assertEquals(LifePlanner.Goal.WOOD,directed.get(expansionIndex).goal());
        for(int i=0;i<baseline.size();i++)
            if(java.util.Set.of(LifePlanner.Goal.MINE,LifePlanner.Goal.STORAGE,LifePlanner.Goal.WORKSHOP,
                    LifePlanner.Goal.FARM,LifePlanner.Goal.COOK,LifePlanner.Goal.REPAIR).contains(baseline.get(i).goal()))
                assertEquals(baseline.get(i),directed.get(i));
        // No expanded authority while hungry, at night, or injured.
        healthyRank(planner,12,20,6000,0);
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        healthyRank(planner,20,20,14000,100);
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        healthyRank(planner,20,13,6000,100);
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.WOOD));
        Files.delete(dir.resolve("director-enabled"));inbox.poll();
        assertEquals(baseline,healthyRank(planner,20,20,6000,100));
    }

    private static java.util.List<LifePlanner.Candidate> healthyRank(LifePlanner planner,double food,double health,long time,int reserve){
        return planner.rank(food,health,reserve,true,true,true,false,false,false,time,
            false,false,false,false,true,false,true,215,245,false,true,true,0,0);
    }

    @Test void directorMaintenanceTargetsGroundsAndFallsBackWhenNoRequest()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        Files.createFile(dir.resolve("goals-enabled"));
        Files.createFile(dir.resolve("director-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        var inbox=new GoalInbox(dir);inbox.poll();
        var planner=new LifePlanner(dir.resolve("experience.yml"),java.util.logging.Logger.getAnonymousLogger());
        var baseline=healthyRank(planner,20,20,6000,100);
        planner.attachGoalInbox(inbox);
        assertEquals(baseline,healthyRank(planner,20,20,6000,100));
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tMAINTAIN\n");
        inbox.poll();
        var directed=healthyRank(planner,20,20,6000,100);
        assertTrue(planner.intelligenceProbe(LifePlanner.Goal.LANDSCAPE));
        assertFalse(planner.intelligenceProbe(LifePlanner.Goal.WORKSHOP));
        assertEquals(baseline.getFirst(),directed.getFirst());
        planner.intelligenceResult(false,0,0);inbox.poll();
        assertEquals(baseline,healthyRank(planner,20,20,6000,100));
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

}
