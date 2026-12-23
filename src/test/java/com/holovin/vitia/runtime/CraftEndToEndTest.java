package com.holovin.vitia.runtime;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CraftEndToEndTest {
    @TempDir Path root;

    @Test void dispatchExecutionAndDurableReceipt() throws Exception {
        var dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("nav.sock");
        var db=dir.resolve("craft.db");
        var mailbox=new CraftFeedbackMailbox(dir);
        long now=System.currentTimeMillis();
        String skill=InventorySkills.CRAFT_BREAD;
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
        var model=new WorldModel("vitia",1,Map.of("inventory.wheat3",present,"inventory.bread_room",present,"workbench.access",present));
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(skill),now);
        var plan=new ShadowRuntime.Assessment("FOOD_READY",Set.of("inventory.bread"),List.of(skill),Set.of());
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
            var port=new BreadExecution.Port(){
                private BreadExecution.Stock stock=new BreadExecution.Stock(3,0,0);
                public BreadExecution.Stock stock(){return stock;}
                public boolean safe(String s){return true;}
                public boolean craftOne(String s){stock=new BreadExecution.Stock(0,1,0);return true;}
            };
            var result=executor.execute(request,snapshot,now+1,3000,skills,false,port);
            assertEquals(BridgeContract.Admission.ACCEPT,result.admission());
            assertEquals(BreadExecution.Result.VERIFIED,result.execution());
            assertEquals(BridgeContract.Admission.DUPLICATE,executor.execute(request,snapshot,now+2,3000,skills,false,port).admission());
            assertEquals(new BreadExecution.Stock(0,1,0),port.stock());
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
            }
        }
    }
}
