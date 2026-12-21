package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class PerceptionOutboxTest {
    @TempDir Path dir;
    @Test void optInAndExactAckReplayAcrossRestart()throws Exception{
        var outbox=new PerceptionOutbox(dir);
        outbox.poll();outbox.sight("ZOMBIE");outbox.poll();
        assertFalse(Files.exists(dir.resolve("events.tsv")));
        Files.createFile(dir.resolve("enabled"));
        outbox.poll();
        outbox.sight("ZOMBIE");outbox.impact("PLAYER",4);outbox.death();outbox.poll();
        String original=Files.readString(dir.resolve("events.tsv"));
        assertEquals("VITIA-PERCEPTION\t1\n1\tSIGHT\tentity:ZOMBIE\n2\tIMPACT\tentity:PLAYER\t-4.0\t0\n3\tDEATH\nEND\n",original);
        var restarted=new PerceptionOutbox(dir);
        restarted.poll();restarted.sight("SHEEP");restarted.poll();
        assertEquals(original,Files.readString(dir.resolve("events.tsv")));
        Files.writeString(dir.resolve("ack.txt"),"2\n");restarted.poll();
        assertEquals(original,Files.readString(dir.resolve("events.tsv")));
        Files.writeString(dir.resolve("ack.txt"),"3\n");restarted.poll();
        assertEquals("VITIA-PERCEPTION\t1\n4\tSIGHT\tentity:SHEEP\nEND\n",Files.readString(dir.resolve("events.tsv")));
    }
    @Test void overflowAndMismatchedAckFailClosed()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        var outbox=new PerceptionOutbox(dir);outbox.poll();
        for(int i=0;i<600;i++)outbox.sight("COW");
        assertEquals(88,outbox.dropped());
        Files.writeString(dir.resolve("ack.txt"),"5\n");outbox.poll();
        assertEquals(1,outbox.errors());
        assertFalse(Files.exists(dir.resolve("events.tsv")));
        Files.writeString(dir.resolve("ack.txt"),"0\n");outbox.poll();
        assertEquals(128,outbox.published());
        assertTrue(Files.readString(dir.resolve("events.tsv")).contains("128\tSIGHT"));
    }
}
