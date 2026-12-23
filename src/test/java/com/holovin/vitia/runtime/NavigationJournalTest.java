package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class NavigationJournalTest {
    @TempDir Path root;
    private NavigationCommand command(long deadline){
        return new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),deadline);
    }
    @Test void restartPreservesUnresolvedCommand()throws Exception{
        var path=root.resolve("navigation.db");var c=command(2100);
        try(var j=new NavigationJournal(path)){assertTrue(j.reserve(c,110));}
        try(var j=new NavigationJournal(path)){
            assertEquals(c,j.pending("vitia").orElseThrow());
            assertFalse(j.reserve(command(5000),2200));
            assertFalse(j.resolve(NavigationFeedback.measure(command(2100),200,false,c.world(),c.to()),2200));
            assertTrue(j.resolve(NavigationFeedback.measure(c,200,false,c.world(),c.to()),2200));
            assertTrue(j.pending("vitia").isEmpty());
            assertTrue(j.reserve(command(5000),2200));
        }
    }
    private BridgeContract.Snapshot snapshot(UUID session,long revision,long sampled,WorldModel.Truth idle){
        return new BridgeContract.Snapshot(BridgeContract.VERSION,session,
            new WorldModel("vitia",revision,Map.of("navigation.external.idle",
                new WorldModel.Observation(idle,sampled,3000))),Set.of(),sampled);
    }
    @Test void sameSessionRequiresFreshNewerIdleEvidence()throws Exception{
        var c=command(2100);
        try(var j=new NavigationJournal(root.resolve("idle.db"))){
            assertTrue(j.reserve(c,110));
            assertFalse(j.reconcileSession(snapshot(c.session(),2,2000,WorldModel.Truth.PRESENT),2200));
            assertFalse(j.reconcileSession(snapshot(c.session(),1,2200,WorldModel.Truth.PRESENT),2200));
            assertFalse(j.reconcileSession(snapshot(c.session(),2,2200,WorldModel.Truth.ABSENT),2200));
            assertFalse(j.reconcileSession(snapshot(c.session(),2,2200,WorldModel.Truth.UNKNOWN),2200));
            assertFalse(j.reconcileSession(snapshot(c.session(),2,2200,WorldModel.Truth.PRESENT),5200));
            assertEquals(c,j.pending("vitia").orElseThrow());
            assertTrue(j.reconcileSession(snapshot(c.session(),2,2200,WorldModel.Truth.PRESENT),2200));
            assertTrue(j.pending("vitia").isEmpty());
            assertFalse(j.reserve(c,2200));
            assertTrue(j.reserve(command(5000),2200));
        }
    }
    @Test void replacementSessionRequiresPostDeadlineSnapshot()throws Exception{
        var c=command(2100);var replacement=UUID.randomUUID();
        try(var j=new NavigationJournal(root.resolve("replacement.db"))){
            assertTrue(j.reserve(c,110));
            assertFalse(j.reconcileSession(snapshot(replacement,1,2000,WorldModel.Truth.UNKNOWN),2200));
            assertTrue(j.reconcileSession(snapshot(replacement,1,2200,WorldModel.Truth.UNKNOWN),2200));
            assertTrue(j.pending("vitia").isEmpty());
        }
    }
}
