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
}
