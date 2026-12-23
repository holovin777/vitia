package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NavigationEndToEndTest {
    @TempDir Path root;
    @Test void commandTraversesSocketAndReceiptResolvesJournal()throws Exception{
        var dir=Files.createDirectory(root.resolve("ipc"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var socket=dir.resolve("nav.sock");
        var mailbox=new NavigationFeedbackMailbox(dir);
        try(var server=new NavigationIpcServer(socket);var journal=new NavigationJournal(dir.resolve("nav.db"))){
            var dispatch=new NavigationDispatch(journal,mailbox,socket);
            long now=System.currentTimeMillis();
            String w="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
            var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,now,3000);
            var model=new WorldModel("vitia",1,Map.of("body.alive",present,"body.health.ready",present,"body.food.ready",present,"private.route.clear."+w+"."+a+"."+b+"."+now,present));
            var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),model,Set.of(NavigationCommand.SKILL),now);
            var intent=new IntelligenceIntent(1,now,IntelligenceIntent.Goal.CRAFT);
            var plan=new SpatialMissionPlanner.Decision(SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS,List.of(b),true);
            assertEquals(NavigationDispatch.Status.SENT_UNCONFIRMED,dispatch.dispatch(snapshot,intent,plan,now));
            var pending=journal.pending("vitia").orElseThrow();
            NavigationCommand received=null;
            for(int i=0;i<100&&received==null;i++){received=server.poll();if(received==null)Thread.sleep(10);}
            assertEquals(pending,received);
            assertEquals(NavigationDispatch.Status.WAITING,dispatch.dispatch(snapshot,intent,plan,now));
            assertNull(server.poll());
            // Simulated physical adapter: no Minecraft world or real movement in this test.
            var feedback=NavigationFeedback.terminal(received,now+1,NavigationFeedback.Outcome.ARRIVED);
            assertTrue(mailbox.publishConfirmed(feedback));
            assertEquals(NavigationDispatch.Status.RESOLVED,dispatch.poll("vitia",now+2));
            assertTrue(journal.pending("vitia").isEmpty());
            assertTrue(mailbox.read(received).isEmpty());
        }finally{Files.deleteIfExists(socket);}
    }
}
