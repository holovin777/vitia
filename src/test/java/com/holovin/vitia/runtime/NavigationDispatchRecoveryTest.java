package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class NavigationDispatchRecoveryTest {
    @TempDir Path directory;
    @Test void restartWaitsForReceiptEvenAfterExpiry()throws Exception{
        Files.setPosixFilePermissions(directory,PosixFilePermissions.fromString("rwx------"));
        var db=directory.resolve("navigation.db");
        var mailbox=new NavigationFeedbackMailbox(directory);
        var command=new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,1,100,
                IntelligenceIntent.Goal.MINE,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
        try(var journal=new NavigationJournal(db)){assertTrue(journal.reserve(command,100));}
        try(var journal=new NavigationJournal(db)){
            var dispatch=new NavigationDispatch(journal,mailbox,directory.resolve("absent.sock"));
            assertEquals(NavigationDispatch.Status.WAITING,dispatch.poll("vitia",200));
            assertEquals(NavigationDispatch.Status.RECONCILE,dispatch.poll("vitia",2200));
            assertEquals(command,journal.pending("vitia").orElseThrow());
            var feedback=NavigationFeedback.terminal(command,2000,NavigationFeedback.Outcome.ARRIVED);
            assertTrue(mailbox.publish(feedback));
            assertEquals(NavigationDispatch.Status.RESOLVED,dispatch.poll("vitia",2300));
            assertTrue(journal.pending("vitia").isEmpty());
            assertTrue(mailbox.read(command).isEmpty());
            assertEquals(NavigationDispatch.Status.IDLE,dispatch.poll("vitia",2400));
        }
    }
    private BridgeContract.Snapshot snapshot(NavigationCommand command,long revision,long sampled,boolean idle){
        return new BridgeContract.Snapshot(1,command.session(),new WorldModel("vitia",revision,
            java.util.Map.of("navigation.external.idle",new WorldModel.Observation(
                idle?WorldModel.Truth.PRESENT:WorldModel.Truth.ABSENT,sampled,3000))),java.util.Set.of(),sampled);
    }
    @Test void receiptDoesNotPermitOldOrBusySensorToAuthorizeAnotherCommand()throws Exception{
        Files.setPosixFilePermissions(directory,PosixFilePermissions.fromString("rwx------"));
        var mailbox=new NavigationFeedbackMailbox(directory);
        var command=new NavigationCommand(1,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,1,100,
            IntelligenceIntent.Goal.EXPLORE,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
        try(var journal=new NavigationJournal(directory.resolve("navigation.db"))){
            var dispatch=new NavigationDispatch(journal,mailbox,directory.resolve("absent.sock"));
            assertTrue(journal.reserve(command,100));
            assertTrue(mailbox.publish(NavigationFeedback.terminal(command,500,NavigationFeedback.Outcome.ARRIVED)));
            assertEquals(NavigationDispatch.Status.RESOLVED,dispatch.reconcile(snapshot(command,1,400,true),600));
            assertEquals(NavigationDispatch.Status.WAITING,dispatch.reconcile(snapshot(command,1,400,true),700));
            assertEquals(NavigationDispatch.Status.WAITING,dispatch.reconcile(snapshot(command,2,450,true),700));
            assertEquals(NavigationDispatch.Status.WAITING,dispatch.reconcile(snapshot(command,2,650,false),700));
            assertEquals(NavigationDispatch.Status.IDLE,dispatch.reconcile(snapshot(command,3,700,true),750));
            assertTrue(journal.pending("vitia").isEmpty());
        }
    }
}
