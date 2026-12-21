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
    @Test void extendedSightingsUseExistingWireFormatAndExposeBackpressure()throws Exception{
        var outbox=new PerceptionOutbox(dir);
        assertFalse(outbox.observe("sensor","HEARTBEAT"));
        Files.createFile(dir.resolve("enabled"));outbox.poll();
        assertTrue(outbox.observe("sensor","HEARTBEAT"));
        assertTrue(outbox.observe("block","STONE"));
        assertTrue(outbox.observe("item","BREAD"));
        assertTrue(outbox.observe("carried","BREAD"));
        assertTrue(outbox.observe("body","FOOD_LOW"));
        assertThrows(IllegalArgumentException.class,()->outbox.observe("player","ALICE"));
        assertThrows(IllegalArgumentException.class,()->outbox.observe("item","PRIVATE NAME"));
        assertEquals(5,outbox.queued());
        outbox.poll();
        assertEquals("VITIA-PERCEPTION\t1\n1\tSIGHT\tsensor:HEARTBEAT\n2\tSIGHT\tblock:STONE\n3\tSIGHT\titem:BREAD\n4\tSIGHT\tcarried:BREAD\n5\tSIGHT\tbody:FOOD_LOW\nEND\n",Files.readString(dir.resolve("events.tsv")));
        assertEquals(new PerceptionOutbox.Transport(5,0,0,"WAITING_ACK"),outbox.transport());
        Files.writeString(dir.resolve("ack.txt"),"5\n");outbox.poll();
        assertEquals(new PerceptionOutbox.Transport(5,5,0,"IDLE"),outbox.transport());
    }
    @Test void measuredPairNeverSplitsAcrossBatchAndReplaysExactly()throws Exception{
        Files.createFile(dir.resolve("enabled"));
        var outbox=new PerceptionOutbox(dir);outbox.poll();
        for(int i=0;i<127;i++)outbox.sight("COW");
        assertTrue(outbox.actionOutcome("goal:WOOD","ordinary:WOOD","SUPPLY",0,.25));
        outbox.sight("SHEEP");outbox.poll();
        String first=Files.readString(dir.resolve("events.tsv"));
        assertTrue(first.endsWith("127\tSIGHT\tentity:COW\nEND\n"));
        assertEquals(127,outbox.published());assertEquals(3,outbox.queued());
        Files.writeString(dir.resolve("ack.txt"),"127\n");outbox.poll();
        String pair=Files.readString(dir.resolve("events.tsv"));
        assertEquals("VITIA-PERCEPTION\t1\n128\tACTION\tgoal:WOOD\tordinary:WOOD\tSUPPLY\n129\tOUTCOME\t128\t0.0\t0.0\t0.25\n130\tSIGHT\tentity:SHEEP\nEND\n",pair);
        assertEquals(130,outbox.published());
        var restarted=new PerceptionOutbox(dir);restarted.poll();
        assertEquals(pair,Files.readString(dir.resolve("events.tsv")));
        Files.writeString(dir.resolve("ack.txt"),"130\n");restarted.poll();
        assertEquals("IDLE",restarted.transport().status());
    }
    @Test void fullQueueDropsWholePair()throws Exception{
        Files.createFile(dir.resolve("enabled"));var outbox=new PerceptionOutbox(dir);outbox.poll();
        for(int i=0;i<512;i++)outbox.sight("COW");
        assertFalse(outbox.actionOutcome("goal:WOOD","ordinary:WOOD","SUPPLY",0,.25));
        assertEquals(2,outbox.dropped());assertEquals(0,outbox.actionSamples());
        assertEquals(512,outbox.queued());
        assertThrows(IllegalArgumentException.class,()->outbox.actionOutcome("goal:WOOD","ordinary:FARM","EAT",0,.25));
    }
}
