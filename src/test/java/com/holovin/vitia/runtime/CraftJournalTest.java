package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class CraftJournalTest {
    @TempDir Path dir;
    @Test void resolvesOnlyMatchingReceipt()throws Exception{
        var session=UUID.randomUUID();
        var c=new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.CRAFT_BREAD,2000);
        try(var j=new CraftJournal(dir.resolve("receipt.db"))){
            assertTrue(j.reserve(new BridgeContract.Request(1,session,c),100));
            assertFalse(j.resolve(new CraftFeedback(1,UUID.randomUUID(),c.id(),"vitia",1,200,BreadExecution.Result.VERIFIED),201));
            assertFalse(j.resolve(new CraftFeedback(1,session,c.id(),"vitia",1,200,BreadExecution.Result.VERIFIED),199));
            var receipt=new CraftFeedback(1,session,c.id(),"vitia",1,200,BreadExecution.Result.VERIFIED);
            assertTrue(j.resolve(receipt,201));
            assertFalse(j.resolve(receipt,202));
            assertFalse(j.reserve(new BridgeContract.Request(1,session,c),203));
        }
    }
    @Test void survivesRestartAndNeverReplaysOldRequest()throws Exception{
        var path=dir.resolve("craft.db");
        var session=UUID.randomUUID();
        var c=new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.CRAFT_BREAD,2000);
        var request=new BridgeContract.Request(1,session,c);
        try(var j=new CraftJournal(path)){assertTrue(j.reserve(request,100));}
        try(var j=new CraftJournal(path)){
            assertEquals(request,j.pending("vitia").orElseThrow());
            var next=new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",2,InventorySkills.CRAFT_BREAD,4000));
            assertFalse(j.reserve(next,2100));
            var world=new WorldModel("vitia",2,Map.of());
            assertFalse(j.reconcileSession(new BridgeContract.Snapshot(1,session,world,Set.of(),2100),2101));
            assertTrue(j.reconcileSession(new BridgeContract.Snapshot(1,UUID.randomUUID(),world,Set.of(),2100),2101));
            assertTrue(j.pending("vitia").isEmpty());
            assertFalse(j.reserve(request,2101));
        }
    }
    @Test void learnsDurableCorrelatedOutcomesOnly()throws Exception{
        var path=dir.resolve("learning.db");
        var session=UUID.randomUUID();
        try(var j=new CraftJournal(path)){
            for(var outcome:List.of(BreadExecution.Result.VERIFIED,BreadExecution.Result.REFUSED,BreadExecution.Result.UNCERTAIN)){
                var c=new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.CRAFT_BREAD,2000);
                assertTrue(j.reserve(new BridgeContract.Request(1,session,c),100));
                assertTrue(j.resolve(new CraftFeedback(1,session,c.id(),"vitia",1,200,outcome),201));
            }
        }
        try(var j=new CraftJournal(path)){
            assertEquals(new SkillLibrary.Evidence(1,0,1),j.learnedSkills("vitia").evidence(InventorySkills.CRAFT_BREAD));
            assertEquals(new SkillLibrary.Evidence(0,0,0),j.learnedSkills("other").evidence(InventorySkills.CRAFT_BREAD));
        }
    }

    @Test void expiredTaskReleasesJournalWithoutFalseSuccess()throws Exception{
        var session=UUID.randomUUID();
        var c=new ActionExecutor.Command(
            UUID.randomUUID(),"vitia",1,InventorySkills.REST,2000);
        var request=new BridgeContract.Request(1,session,c);
        try(var j=new CraftJournal(dir.resolve("expired.db"))){
            assertTrue(j.reserve(request,100));
            assertFalse(j.resolve(new CraftFeedback(
                1,session,c.id(),"vitia",1,2001,
                BreadExecution.Result.VERIFIED),2002));
            var receipt=new CraftFeedback(
                1,session,c.id(),"vitia",1,2001,
                BreadExecution.Result.UNCERTAIN);
            assertFalse(j.resolve(receipt,2000));
            assertTrue(j.resolve(receipt,2002));
            assertTrue(j.pending("vitia").isEmpty());
            assertFalse(j.resolve(receipt,2003));
        }
    }
}
