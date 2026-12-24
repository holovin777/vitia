package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MiningEndToEndTest {
    @TempDir Path root;

    @Test void ore() throws Exception { execute(InventorySkills.MINE,"mining.target.access","work.mining.gained"); }
    @Test void excavation() throws Exception { execute(InventorySkills.EXCAVATE,"mining.wall.access","work.excavation.completed"); }

    private void execute(String skill,String access,String outcome) throws Exception {
        var dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("nav.sock");
        var db=dir.resolve("craft.db");
        var mailbox=new CraftFeedbackMailbox(dir);
        long now=System.currentTimeMillis();
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var model=new WorldModel("vitia",1,Map.of(access,present,"inventory.iron_pickaxe",present));
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(skill),now);
        var decision=ProblemSolver.solve(model,new SkillLibrary("vitia",InventorySkills.catalog()),now,Set.of(outcome),Set.of(skill),InventorySkills.observable(),128);
        assertEquals(ProblemSolver.Status.READY,decision.status());
        var plan=new ShadowRuntime.Assessment("INTENT_"+decision.status().name(),Set.of(outcome),decision.steps().stream().map(ActionPlanner.Action::id).toList(),decision.observe());
        BridgeContract.Request request;
        try(var server=new NavigationIpcServer(socket)) {
            try(var journal=new CraftJournal(db)) {
                var dispatch=new CraftDispatch(journal,mailbox,socket);
                assertEquals("SENT_UNCONFIRMED",dispatch.dispatch(snapshot,plan,now));
                request=journal.pending("vitia").orElseThrow();
            }
            BridgeContract.Request received=null;
            for(int i=0;i<100&&received==null;i++){received=server.pollTask();if(received==null)Thread.sleep(10);}
            assertEquals(request,received);
            var executor=new CoreTaskExecutor();
            var skills=new HashMap<String,ActionPlanner.Action>();
            for(var action:InventorySkills.catalog())skills.put(action.id(),action);
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            var stops=new java.util.concurrent.atomic.AtomicInteger();
            var port=new CoreTaskExecutor.Port(){
                public boolean safe(){return true;}
                public CoreTaskExecutor.State step(){return calls.incrementAndGet()==3?CoreTaskExecutor.State.VERIFIED:CoreTaskExecutor.State.RUNNING;}
                public void interrupt(){stops.incrementAndGet();}
            };
            assertEquals(BridgeContract.Admission.ACCEPT,executor.start(request,snapshot,now+1,3000,skills,false,port));
            assertEquals(CoreTaskExecutor.State.RUNNING,executor.tick(request.session(),now+2,true).orElseThrow().state());
            assertEquals(CoreTaskExecutor.State.RUNNING,executor.tick(request.session(),now+3,true).orElseThrow().state());
            var result=executor.tick(request.session(),now+4,true).orElseThrow();
            assertEquals(CoreTaskExecutor.State.VERIFIED,result.state());
            assertEquals(request.command().id(),result.id());
            assertFalse(executor.busy());
            assertEquals(BridgeContract.Admission.DUPLICATE,executor.start(request,snapshot,now+5,3000,skills,false,port));
            assertEquals(3,calls.get());
            assertEquals(1,stops.get());
            try(var journal=new CraftJournal(db)) {
                var dispatch=new CraftDispatch(journal,mailbox,socket);
                assertEquals("WAITING",dispatch.dispatch(snapshot,plan,now+5));
                assertNull(server.pollTask());
                var receipt=new CraftFeedback(BridgeContract.VERSION,request.session(),request.command().id(),"vitia",1,now+4,BreadExecution.Result.VERIFIED);
                assertTrue(mailbox.publishConfirmed(receipt));
                assertTrue(mailbox.publishConfirmed(receipt));
                assertEquals("VERIFIED",dispatch.reconcile(snapshot,now+5));
                assertTrue(journal.pending("vitia").isEmpty());
                assertTrue(mailbox.read(request).isEmpty());
                assertFalse(journal.reserve(request,now+5));
                assertEquals(1,journal.learnedSkills("vitia").evidence(skill).successes());
            }
        }
    }
}
