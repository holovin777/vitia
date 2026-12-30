package com.holovin.vitia.runtime;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeDiagnosticsTest {
    @TempDir Path dir;
    private static final long NOW=10000;
    private BridgeContract.Snapshot snapshot(int protocol,long sampled,Map<String,WorldModel.Truth> facts,Set<String> skills){
        var observations=new HashMap<String,WorldModel.Observation>();
        facts.forEach((k,v)->observations.put(k,new WorldModel.Observation(v,sampled,3000)));
        return new BridgeContract.Snapshot(protocol,UUID.randomUUID(),new WorldModel("private-character",1,observations),skills,sampled);
    }
    private Map<String,WorldModel.Truth> facts(){
        return Map.of("body.alive",WorldModel.Truth.PRESENT,"world.storm",WorldModel.Truth.PRESENT);
    }
    @Test void distinguishesIpcFailuresAndGateReasons(){
        var storm=snapshot(BridgeContract.VERSION,NOW,facts(),Set.of());
        assertEquals(RuntimeDiagnostics.Ipc.FRESH,RuntimeDiagnostics.ipc(storm,NOW));
        assertEquals(RuntimeDiagnostics.Ipc.STALE,RuntimeDiagnostics.ipc(storm,NOW+3000));
        assertEquals(RuntimeDiagnostics.Ipc.FUTURE,RuntimeDiagnostics.ipc(storm,NOW-1));
        assertEquals(RuntimeDiagnostics.Ipc.PROTOCOL_MISMATCH,RuntimeDiagnostics.ipc(snapshot(9,NOW,facts(),Set.of()),NOW));
        assertEquals(RuntimeDiagnostics.Ipc.BODY_UNAVAILABLE,RuntimeDiagnostics.ipc(snapshot(1,NOW,Map.of(),Set.of()),NOW));
        var packet=RuntimeDiagnostics.sample(storm,-1,RuntimeDiagnostics.Ipc.FRESH,NOW,"BLOCKED","NONE","PUBLISHED","IDLE","IDLE","WAITING_FOR_INTENT");
        assertEquals("STORM_NO_PERMISSIONS",packet.reason());
        assertEquals("-",packet.offers());
        assertFalse(packet.encode().contains("private-character"));
        assertEquals(packet,RuntimeDiagnostics.decode(packet.encode()));
    }
    @Test void reportsActualOffersWithoutInventingAWorkOrder(){
        var s=snapshot(1,NOW,Map.of("body.alive",WorldModel.Truth.PRESENT),Set.of(InventorySkills.PLANT));
        var p=RuntimeDiagnostics.sample(s,-1,RuntimeDiagnostics.Ipc.FRESH,NOW,"READY","NONE","PUBLISHED","IDLE","IDLE","WAITING_FOR_INTENT");
        assertEquals("MAINTAIN",p.offers());
        assertEquals("WAITING_FOR_INTELLIGENCE",p.reason());
        var missing=RuntimeDiagnostics.sample(null,9,RuntimeDiagnostics.Ipc.PROTOCOL_MISMATCH,NOW,"WAITING_FOR_SNAPSHOT","NONE","DISABLED","DISABLED","DISABLED","DISABLED");
        assertTrue(missing.describe(NOW).contains("compatibility=MISMATCH"));
    }
    @Test void atomicPrivateStatusRejectsStaleFutureAndMalformedFiles()throws Exception{
        Path snapshot=dir.resolve("snapshot.bin"),status=dir.resolve(RuntimeDiagnostics.FILE);
        var p=new RuntimeDiagnostics.Packet(NOW,"1.3.16",1,1,RuntimeDiagnostics.Ipc.FRESH,0,"READY","EAT","NONE","PUBLISHED","IDLE","IDLE","WAITING_FOR_INTENT","WAITING_FOR_INTELLIGENCE");
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW).contains("heartbeat=MISSING"));
        RuntimeDiagnostics.publish(snapshot,p);
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW+1).contains("version=1.3.16"));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW+1,"1.3.16").contains("version alignment=MATCH"));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW+1,"1.3.15").contains("version alignment=MISMATCH"));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW+25001,"1.3.16").contains("version alignment=UNKNOWN"));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW+25001).contains("version=UNKNOWN"));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW-1).contains("version=UNKNOWN"));
        Files.writeString(status,"invalid");
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW).contains("heartbeat=INVALID"));
        Files.delete(status);
        Path target=Files.writeString(dir.resolve("other"),"sentinel");
        Files.createSymbolicLink(status,target);
        assertThrows(IOException.class,()->RuntimeDiagnostics.publish(snapshot,p));
        assertTrue(RuntimeDiagnostics.describe(snapshot,NOW).contains("heartbeat=INVALID"));
        assertEquals("sentinel",Files.readString(target));
    }
    @Test void transportReportsIncompatibleFrameVersionWithoutParsingPayload()throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){out.writeInt(0x56495449);out.writeShort(9);}
        var ex=assertThrows(BridgeTransport.IncompatibleVersionException.class,()->BridgeTransport.read(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(9,ex.observed());
    }
}
