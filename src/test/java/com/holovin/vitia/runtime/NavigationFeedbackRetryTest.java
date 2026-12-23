package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class NavigationFeedbackRetryTest {
    @TempDir Path directory;
    @Test void identicalRetryConfirmsButConflictDoesNotOverwrite()throws Exception{
        Files.setPosixFilePermissions(directory,PosixFilePermissions.fromString("rwx------"));
        var mailbox=new NavigationFeedbackMailbox(directory);
        var session=UUID.randomUUID();var id=UUID.randomUUID();
        var original=new NavigationFeedback(BridgeContract.VERSION,session,id,"vitia",1,100,NavigationFeedback.Outcome.ARRIVED);
        var conflict=new NavigationFeedback(BridgeContract.VERSION,session,id,"vitia",1,100,NavigationFeedback.Outcome.INTERRUPTED);
        assertTrue(mailbox.publishConfirmed(original));
        assertTrue(mailbox.publishConfirmed(original));
        assertFalse(mailbox.publishConfirmed(conflict));
        assertTrue(mailbox.publishConfirmed(original));
    }
}
