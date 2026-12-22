package com.holovin.vitia.runtime;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BridgeCodecTest {
    private final UUID session=UUID.randomUUID();
    private BridgeContract.Request request(){
        return new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",3,"craft",100));
    }
    @Test void snapshotRoundTrip() throws IOException {
        var world=WorldModel.empty("vitia").update(3,Map.of("iron",new WorldModel.Observation(WorldModel.Truth.PRESENT,10,100),"wood",new WorldModel.Observation(WorldModel.Truth.UNKNOWN,10,100)));
        var s=new BridgeContract.Snapshot(1,session,world,Set.of("craft","store"),10);
        assertEquals(s,BridgeCodec.snapshot(BridgeCodec.encode(s)));
        assertArrayEquals(BridgeCodec.encode(s).payload(),BridgeCodec.encode(s).payload());
    }
    @Test void commandAndReceiptRoundTrip() throws IOException {
        var r=request();assertEquals(r,BridgeCodec.request(BridgeCodec.encode(r)));
        var receipt=new ActionExecutor.Receipt(r.command().id(),"vitia",SkillLibrary.Outcome.VERIFIED_SUCCESS);
        assertEquals(receipt,BridgeCodec.receipt(BridgeCodec.encode(receipt)));
    }
    @Test void rejectsWrongKindTruncationAndTrailingData() throws IOException {
        var f=BridgeCodec.encode(request());var b=f.payload();
        assertThrows(IOException.class,()->BridgeCodec.snapshot(f));
        for(int size:new int[]{b.length-1,b.length+1})
            assertThrows(IOException.class,()->BridgeCodec.request(new BridgeTransport.Frame(f.kind(),Arrays.copyOf(b,size))));
    }
    @Test void rejectsExcessEntriesAndLongText() {
        var map=new HashMap<String,WorldModel.Observation>();
        for(int i=0;i<1025;i++)map.put("fact"+i,new WorldModel.Observation(WorldModel.Truth.PRESENT,0,100));
        var s=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,map),Set.of(),0);
        assertThrows(IOException.class,()->BridgeCodec.encode(s));
        var r=new BridgeContract.Request(1,session,new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,"x".repeat(513),100));
        assertThrows(IOException.class,()->BridgeCodec.encode(r));
    }
}
