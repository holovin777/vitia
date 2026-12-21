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
}
