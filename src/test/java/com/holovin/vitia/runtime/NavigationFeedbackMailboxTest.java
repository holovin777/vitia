package com.holovin.vitia.runtime;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class NavigationFeedbackMailboxTest {
    @TempDir Path root;
    @Test void receiptSurvivesReopenAndCannotBeOverwritten()throws Exception{
        var dir=Files.createDirectory(root.resolve("feedback"),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var c=new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
        var box=new NavigationFeedbackMailbox(dir);
        assertTrue(box.read(c).isEmpty());
        var r=NavigationFeedback.measure(c,200,false,c.world(),c.to());
        assertTrue(box.publish(r));
        var wrong=NavigationFeedback.measure(c,201,true,c.world(),c.from());
        assertFalse(box.publish(wrong));
        box=new NavigationFeedbackMailbox(dir);
        assertEquals(r,box.read(c).orElseThrow());
        assertFalse(box.acknowledge(c,wrong));
        assertTrue(box.acknowledge(c,r));
        assertTrue(box.read(c).isEmpty());
    }
}
