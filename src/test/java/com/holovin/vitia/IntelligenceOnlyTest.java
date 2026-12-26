package com.holovin.vitia;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class IntelligenceOnlyTest {
    @TempDir Path dir;
    private LifePlanner planner;
    private GoalInbox inbox;

    private void restart(){
        planner=new LifePlanner(dir.resolve("experience.yml"),Logger.getAnonymousLogger());
        inbox=new GoalInbox(dir);
        planner.attachGoalInbox(inbox);
        inbox.poll();
    }

    @BeforeEach void setup() throws Exception {
        for(String marker:new String[]{"enabled","goals-enabled","director-enabled"})
            Files.createFile(dir.resolve(marker));
        restart();
    }

    private void publish(int cursor,String intent,long issued) throws Exception {
        Files.writeString(dir.resolve("ack.txt"),cursor+"\n");
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t"+cursor+"\t"+issued+"\t"+intent+"\n");
        inbox.poll();
    }

    private GoalInbox.Request localOrder(double food,double health,int reserve,boolean timber,boolean grounds){
        var sample=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(food,health,reserve,20,
            timber,false,false,grounds,PhysicalCapabilities.Reason.NO_REVERSIBLE_FRONTIER,PhysicalCapabilities.Reason.READY));
        return planner.physicalOrder(sample,food,health);
    }

    @Test void reportsWorldPhaseWithoutLegacyRanking(){
        planner.observeWorldTime(22347);
        assertTrue(planner.describe().contains(" | night"));
        planner.observeWorldTime(23000);
        assertTrue(planner.describe().contains(" | day"));
    }

    @Test void refugeDiagnosticsDoNotClaimDaytime(){
        assertEquals("refuge hold",WanderController.reportedNightState("daytime",22347,true,true));
        assertEquals("night safety pending",WanderController.reportedNightState("daytime",22347,true,false));
        assertEquals("daytime",WanderController.reportedNightState("daytime",1000,false,false));
    }

    @Test void noLegacyFallbackEvenWithoutMailbox(){
        var disconnected=new LifePlanner(dir.resolve("other.yml"),Logger.getAnonymousLogger());
        var available=PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
                20,20,80,20,true,false,false,true,PhysicalCapabilities.Reason.READY));
        assertNull(disconnected.physicalOrder(available,20,20));
        assertNull(localOrder(20,20,80,true,true));
        var retired=java.util.Set.of("attachBrain","rank","promoteOptional","useIntelligenceOnly","intelligenceOnly","intelligenceProbe");
        assertFalse(java.util.Arrays.stream(LifePlanner.class.getDeclaredMethods()).anyMatch(m->retired.contains(m.getName())));
        assertFalse(java.util.Arrays.stream(LifePlanner.class.getDeclaredMethods()).anyMatch(m->m.getName().equals("operational")));
        assertThrows(ClassNotFoundException.class,()->Class.forName("com.holovin.vitia.BrainDecisions"));
        assertThrows(ClassNotFoundException.class,()->Class.forName("com.holovin.vitia.WorkRotation"));
    }

    @Test void retiredLocalSchedulersCannotBeCalledOnPaper(){
        var retired=java.util.Set.of(
                "startFoodSurvey", "failedProbeDelay", "survivalGoal", "completionProject",
                "homeFuelWork", "committedResourceWork", "directorSurvey", "localProject",
                "standbySettlementWork", "nightIndoorWork", "projectMetric", "projectStatus",
                "projectAvailable", "resourceGoalDone", "localWorkMetric", "standbyWorkMetric", "deferProject", "deferStalledProject");
        var methods=java.util.Arrays.stream(WanderController.class.getDeclaredMethods())
                .map(java.lang.reflect.Method::getName).collect(java.util.stream.Collectors.toSet());
        assertTrue(java.util.Collections.disjoint(retired,methods));
        var retiredFields=java.util.Set.of("committedProject","completionRetry","projectStalls","standbyRestUntil","localProjects","standbyProjects","standbyWorkActions","localProjectActions");
        assertFalse(java.util.Arrays.stream(WanderController.class.getDeclaredFields())
                .anyMatch(f->retiredFields.contains(f.getName())));
        // The authorized and safety execution paths must still exist.
        assertTrue(methods.containsAll(java.util.Set.of("physicalWork","directedMining","nightRoutine","returnRescue")));
    }

    @Test void durableExperienceRemainsReadableAcrossRestart() throws Exception {
        planner.observe(LifePlanner.Goal.WOOD,true,2);
        planner.save();
        var file=dir.resolve("experience.yml");
        var before=Files.readString(file);
        assertTrue(before.contains("format: 1"));
        restart();
        assertTrue(planner.describe().contains("WOOD: 0.1 s / 2"));
        assertEquals(before,Files.readString(file));
        planner.observe(LifePlanner.Goal.WOOD,true,3);
        planner.save();
        restart();
        assertTrue(planner.describe().contains("WOOD: 0.2 s / 5"));
    }

    @Test void advertisesOnlyCurrentCapabilities() throws Exception {
        planner.beginTick();
        planner.physicalOrder(PhysicalCapabilities.evaluate(new PhysicalCapabilities.Evidence(
                20,20,80,20,true,false,false,true,PhysicalCapabilities.Reason.READY)),20,20);
        planner.endTick();
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("affordances.tsv"))
                .matches("VITIA-AFFORDANCES\\t1\\t[0-9]+\\tEXPLORE,GATHER,MAINTAIN\\n"));
        planner.beginTick();
        planner.endTick();
        assertEquals("-",inbox.capabilitiesStatus());
    }

    @Test void reconnectAndRestartKeepAcknowledgedWorkClosed() throws Exception {
        publish(1,"GATHER",System.currentTimeMillis());
        assertNull(localOrder(20,20,80,false,true));
        assertNull(localOrder(20,20,12,true,true));
        var order=localOrder(20,20,80,true,true);
        assertNotNull(order);
        Files.delete(dir.resolve("director-enabled"));
        inbox.poll();
        assertFalse(planner.authorized(order));
        assertNull(localOrder(20,20,80,true,true));
        Files.createFile(dir.resolve("director-enabled"));
        inbox.poll();
        assertTrue(planner.authorized(order));
        planner.completeOrder(order,true,0,0,2);
        assertFalse(planner.authorized(order));
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tGATHER\tHANDLED\t0.0\t0\t2\n"));
        restart();
        assertNull(localOrder(20,20,80,true,true));
        publish(2,"MAINTAIN",System.currentTimeMillis());
        assertNull(localOrder(20,20,80,true,false));
        assertNotNull(localOrder(20,20,80,true,true));
    }

    @Test void foodOrderRequiresSafeBodyAndProbesNeverEarnReward() throws Exception {
        publish(1,"EAT",System.currentTimeMillis());
        assertNull(localOrder(8,20,0,true,true));
        assertNull(localOrder(10,12,0,true,true));
        assertNull(localOrder(20,20,80,true,true));
        var order=localOrder(10,20,0,false,false);
        assertNotNull(order);
        planner.completeOrder(order,false,2,3,0);
        inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tEAT\tPROBED\t0.0\t0\n"));
    }

    @Test void staleMalformedAndSurveyOrdersCannotAuthorizeLocalJobs() throws Exception {
        publish(1,"GATHER",System.currentTimeMillis()-GoalInbox.TTL-1000);
        assertNull(localOrder(20,20,80,true,true));
        inbox.poll();
        publish(2,"INVALID",System.currentTimeMillis());
        assertFalse(planner.directorEnabled());
        publish(3,"EXPLORE",System.currentTimeMillis());
        assertNull(localOrder(20,20,80,true,true));
        assertNotNull(planner.explorationOffer(true,20,20));
    }
    @Test void paperHasNoRetiredModeSwitchOrDisabledHandlers(){
        assertFalse(java.util.Arrays.stream(VitiaPlugin.class.getDeclaredFields())
                .anyMatch(f->f.getName().equals("coreExclusive")));
        var retired=java.util.Set.of("onVitiaGuard","onGiftDrop","onNearbyChat","feedSurvival","saveSite","collectGifts","discardSocialSurplus","consumeSurvivalFood","socialChat");
        assertFalse(java.util.Arrays.stream(VitiaPlugin.class.getDeclaredMethods())
                .anyMatch(m->retired.contains(m.getName())));
    }
    @Test void durableExperienceCountersSaturateWithoutOverflow(){
        planner.observe(LifePlanner.Goal.WOOD,true,2);
        planner.observe(LifePlanner.Goal.WOOD,true,Long.MAX_VALUE);
        planner.save();
        var restored=new LifePlanner(dir.resolve("experience.yml"),Logger.getAnonymousLogger());
        assertTrue(restored.describe().contains(" / 1000000000000"));
        assertFalse(restored.describe().contains("Experience file unavailable"));
    }
}
