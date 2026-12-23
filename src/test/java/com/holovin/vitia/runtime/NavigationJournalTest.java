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
}
