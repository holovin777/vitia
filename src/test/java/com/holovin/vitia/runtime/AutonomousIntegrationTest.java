package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class AutonomousIntegrationTest {
    @TempDir Path root;

    @Test void autonomousPrerequisiteExecutionAndDurableReceipt() throws Exception {
        var dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("nav.sock");
        var db=dir.resolve("craft.db");
        var mailbox=new CraftFeedbackMailbox(dir);
        long now=System.currentTimeMillis();
        String skill=InventorySkills.STOW;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var model=new WorldModel("vitia",1,Map.of("storage.room_recipe_one_stack",present));
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(skill),now);
        var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.CRAFT);
        var parent=IntentPlanner.goal(intent.goal());
        var candidates=AutonomousSubgoals.find(model,now,parent,InventorySkills.catalog(),Set.of(skill));
        var plan=AutonomousSubgoals.executable(candidates,Set.of(skill)).orElseThrow();
        assertEquals(List.of(skill),plan.hypotheticalSteps());
        assertFalse(parent.equals(plan.goal()));
        BridgeContract.Request request;
        try(var server=new NavigationIpcServer(socket)) {
            try(var journal=new CraftJournal(db)) {
                var dispatch=new CraftDispatch(journal,mailbox,socket);
                assertEquals("SENT_UNCONFIRMED",dispatch.dispatch(snapshot,plan,now));
                request=journal.pending("vitia").orElseThrow();
            }
            BridgeContract.Request received=null;
            for(int i=0;i<100&&received==null;i++){received=server.pollCraft();if(received==null)Thread.sleep(10);}
            assertEquals(request,received);
            var executor=new CraftTickExecutor();
            var skills=new HashMap<String,ActionPlanner.Action>();
            for(var action:InventorySkills.catalog())skills.put(action.id(),action);
            var port=new StorageExecution.Port(){
                private StorageExecution.Stock stock=new StorageExecution.Stock(Map.of("STONE",40),Map.of("STONE",5));
                public StorageExecution.Stock stock(){return stock;}
                public boolean safe(){return true;}
                public int capacity(String item){return 20;}
                public boolean transfer(String item,int count){stock=new StorageExecution.Stock(Map.of(item,40-count),Map.of(item,5+count));return true;}
            };
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.Supplier<BreadExecution.Result> storage=()->{
                calls.incrementAndGet();
                return BreadExecution.Result.valueOf(StorageExecution.execute(port,Map.of("STONE",20)).name());
            };
            var result=executor.execute(request,snapshot,now+1,3000,skills,false,null,storage);
            assertEquals(BridgeContract.Admission.ACCEPT,result.admission());
            assertEquals(BreadExecution.Result.VERIFIED,result.execution());
            assertEquals(BridgeContract.Admission.DUPLICATE,executor.execute(request,snapshot,now+2,3000,skills,false,null,storage).admission());
            assertEquals(1,calls.get());
            assertEquals(new StorageExecution.Stock(Map.of("STONE",20),Map.of("STONE",25)),port.stock());
            try(var journal=new CraftJournal(db)) {
                var dispatch=new CraftDispatch(journal,mailbox,socket);
                assertEquals("WAITING",dispatch.dispatch(snapshot,plan,now+2));
                assertNull(server.pollCraft());
                var receipt=new CraftFeedback(BridgeContract.VERSION,request.session(),request.command().id(),"vitia",1,now+1,result.execution());
                assertTrue(mailbox.publishConfirmed(receipt));
                assertTrue(mailbox.publishConfirmed(receipt));
                assertEquals("VERIFIED",dispatch.reconcile(snapshot,now+2));
                assertTrue(journal.pending("vitia").isEmpty());
                assertTrue(mailbox.read(request).isEmpty());
                assertFalse(journal.reserve(request,now+2));
                assertEquals(1,journal.learnedSkills("vitia").evidence(skill).successes());
                var refreshed=new WorldModel("vitia",2,Map.of("inventory.recipe_room3",present,"inventory.pick_room",present));
                assertTrue(AutonomousSubgoals.executable(AutonomousSubgoals.find(refreshed,now+2,parent,InventorySkills.catalog(),Set.of(skill),journal.learnedSkills("vitia")),Set.of(skill)).isEmpty());
            }
        }
    }
}
