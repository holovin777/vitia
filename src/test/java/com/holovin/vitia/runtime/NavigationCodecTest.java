package com.holovin.vitia.runtime;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NavigationCodecTest {
    @Test void roundTripAndRejectMalformedFrames()throws Exception{
        var c=new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
        var frame=BridgeCodec.encode(c);
        var bytes=new ByteArrayOutputStream();BridgeTransport.write(bytes,frame);
        assertEquals(c,BridgeCodec.navigation(BridgeTransport.read(new ByteArrayInputStream(bytes.toByteArray()))));
        byte[] payload=frame.payload();
        assertThrows(IOException.class,()->BridgeCodec.navigation(new BridgeTransport.Frame(BridgeTransport.Kind.REQUEST,payload)));
        assertThrows(IOException.class,()->BridgeCodec.navigation(new BridgeTransport.Frame(frame.kind(),Arrays.copyOf(payload,payload.length+1))));
        assertThrows(IOException.class,()->BridgeCodec.navigation(new BridgeTransport.Frame(frame.kind(),Arrays.copyOf(payload,payload.length-1))));
        payload[3]=99;
        assertThrows(IOException.class,()->BridgeCodec.navigation(new BridgeTransport.Frame(frame.kind(),payload)));
        assertEquals(3,BridgeTransport.Kind.ERROR.ordinal());
    }
}
