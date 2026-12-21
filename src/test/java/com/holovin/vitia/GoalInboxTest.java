package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class GoalInboxTest {
    @TempDir Path dir;
    @Test void optInEligibilityAndResultSurviveRestart()throws Exception{
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        long now=System.currentTimeMillis();
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+now+"\tEAT\n");
        var inbox=new GoalInbox(dir);
        Files.createFile(dir.resolve("enabled"));inbox.poll();
        assertNull(inbox.eligible(true,false,10,20,true));
        Files.createFile(dir.resolve("goals-enabled"));inbox.poll();
        assertNull(inbox.eligible(true,true,10,20,true));
        assertNull(inbox.eligible(true,false,7,20,true));
        assertNull(inbox.eligible(true,false,10,12,true));
        assertNull(inbox.eligible(true,false,10,20,false));
        var request=inbox.eligible(true,false,10,20,true);
        assertNotNull(request);
        inbox.finish(request,"HANDLED",2,3);inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).endsWith("\tHANDLED\t2.0\t3\n"));
        var restarted=new GoalInbox(dir);restarted.poll();
        assertNull(restarted.eligible(true,false,10,20,true));
    }
    @Test void expiredAndUnsupportedDoNotAuthorizeActions()throws Exception{
        Files.createFile(dir.resolve("enabled"));Files.createFile(dir.resolve("goals-enabled"));
        Files.writeString(dir.resolve("ack.txt"),"40\n");
        var inbox=new GoalInbox(dir);
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t39\t"+(System.currentTimeMillis()-20000)+"\tEAT\n");
        inbox.poll();inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tEXPIRED\t"));
        Files.writeString(dir.resolve("goal.tsv"),"VITIA-GOAL\t1\t40\t"+System.currentTimeMillis()+"\tEXPLORE\n");
        inbox.poll();inbox.poll();
        assertTrue(Files.readString(dir.resolve("goal-result.tsv")).contains("\tUNSUPPORTED\t"));
        assertNull(inbox.eligible(true,false,10,20,true));
    }
}
