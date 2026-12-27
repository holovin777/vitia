package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class ActionLearningTest {
    @TempDir Path dir;
    @Test void actualMeasuredGainsOnlyAndIndependentOfGoalMarker()throws Exception{
        var outbox=new PerceptionOutbox(dir);
        var learning=new ActionLearning(outbox);
        learning.ate(5);assertEquals(0,outbox.queued());
        Files.createFile(dir.resolve("enabled"));outbox.poll();
        learning.ordinary(LifePlanner.Goal.WOOD,false,0,0,8);
        learning.ordinary(LifePlanner.Goal.WOOD,true,0,0,0);
        learning.ordinary(LifePlanner.Goal.WOOD,true,0,0,-4);
        learning.ordinary(LifePlanner.Goal.EXPLORE,true,0,10,10);
        assertEquals(0,outbox.queued());
        learning.ordinary(LifePlanner.Goal.WOOD,true,0,0,4);
        learning.ordinary(LifePlanner.Goal.WOOD,true,0,0,4);
        learning.ordinary(LifePlanner.Goal.FARM,true,0,3,0);
        learning.ate(5);
        assertEquals(6,outbox.queued());assertEquals(3,outbox.actionSamples());
        outbox.poll();
        String batch=Files.readString(dir.resolve("events.tsv"));
        assertTrue(batch.contains("1\tACTION\tgoal:WOOD\tordinary:WOOD\tSUPPLY\n2\tOUTCOME\t1\t0.0\t0.0\t0.25\n"));
        assertTrue(batch.contains("3\tACTION\tgoal:FOOD\tordinary:FARM\tEAT\n4\tOUTCOME\t3\t0.0\t0.0\t0.25\n"));
        assertTrue(batch.contains("5\tACTION\tgoal:FOOD\tordinary:EAT\tEAT\n6\tOUTCOME\t5\t0.0\t5.0\t0.0\n"));
    }
    @Test void verifiedCoreFoodUsesExistingIntelligenceVocabulary()throws Exception{
        var outbox=new PerceptionOutbox(dir);
        var learning=new ActionLearning(outbox);
        Files.createFile(dir.resolve("enabled"));outbox.poll();
        learning.coreFood("HARVEST",1.0/3);
        learning.coreFood("CRAFT",1.0/12);
        learning.coreFood("HARVEST",0);
        learning.ate(5);
        assertEquals(3,outbox.actionSamples());
        outbox.poll();
        String batch=Files.readString(dir.resolve("events.tsv"));
        assertTrue(batch.contains("ordinary:FARM"));
        assertTrue(batch.contains("ordinary:COOK"));
        assertTrue(batch.contains("ordinary:EAT"));
    }
}
