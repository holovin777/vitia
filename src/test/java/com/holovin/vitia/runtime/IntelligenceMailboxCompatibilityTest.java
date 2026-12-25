package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;
class IntelligenceMailboxCompatibilityTest {
    @TempDir Path directory;
    @Test void passiveGoalsDoNotPreventAutonomousSurvival() throws IOException {
        var file=directory.resolve("goal.tsv");
        for(String goal:java.util.List.of("OBSERVE","RECOVER","KEEP_DISTANCE","INVESTIGATE","REVISIT","CONNECT")){
            Files.writeString(file,"VITIA-GOAL\t1\t1\t1000\t"+goal+"\n");
            assertTrue(IntelligenceIntent.read(file,1001).isEmpty());
        }
        Files.writeString(file,"VITIA-GOAL\t1\t1\t1000\tEAT\n");
        assertEquals(IntelligenceIntent.Goal.EAT,IntelligenceIntent.read(file,1001).orElseThrow().goal());
        Files.writeString(file,"VITIA-GOAL\t1\t"+Long.MAX_VALUE+"\t1000\tEAT\n");
        assertThrows(IOException.class,()->IntelligenceIntent.read(file,1001));
        Files.writeString(file,"VITIA-GOAL\t1\t1\t1000\tINVALID\n");
        assertThrows(IOException.class,()->IntelligenceIntent.read(file,1001));
    }
}
