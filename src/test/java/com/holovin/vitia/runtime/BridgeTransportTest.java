package com.holovin.vitia.runtime;
import java.io.*;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BridgeTransportTest {
    private byte[] encode(BridgeTransport.Frame f) throws IOException {
        var out=new ByteArrayOutputStream();BridgeTransport.write(out,f);return out.toByteArray();
    }
    @Test void roundTripMultipleFrames() throws IOException {
        var out=new ByteArrayOutputStream();
        for(var kind:BridgeTransport.Kind.values()) BridgeTransport.write(out,new BridgeTransport.Frame(kind,new byte[]{1,2,3}));
        var in=new ByteArrayInputStream(out.toByteArray());
        for(var kind:BridgeTransport.Kind.values()) {
            var f=BridgeTransport.read(in);assertEquals(kind,f.kind());assertArrayEquals(new byte[]{1,2,3},f.payload());
        }
        assertThrows(EOFException.class,()->BridgeTransport.read(in));
    }
    @Test void rejectsOversizeAndTruncatedPayload() throws IOException {
        assertThrows(IllegalArgumentException.class,()->new BridgeTransport.Frame(BridgeTransport.Kind.REQUEST,new byte[65537]));
        var bytes=encode(new BridgeTransport.Frame(BridgeTransport.Kind.REQUEST,new byte[]{1,2}));
        assertThrows(EOFException.class,()->BridgeTransport.read(new ByteArrayInputStream(Arrays.copyOf(bytes,bytes.length-1))));
        bytes[7]=127;
        assertThrows(IOException.class,()->BridgeTransport.read(new ByteArrayInputStream(bytes)));
    }
    @Test void rejectsInvalidHeader() throws IOException {
        var bytes=encode(new BridgeTransport.Frame(BridgeTransport.Kind.REQUEST,new byte[0]));
        var magic=bytes.clone();magic[0]=0;
        var version=bytes.clone();version[5]=99;
        var kind=bytes.clone();kind[6]=99;
        for(var invalid:new byte[][]{magic,version,kind})
            assertThrows(IOException.class,()->BridgeTransport.read(new ByteArrayInputStream(invalid)));
    }
    @Test void frameOwnsItsPayload() {
        var bytes=new byte[]{1};var frame=new BridgeTransport.Frame(BridgeTransport.Kind.SNAPSHOT,bytes);
        bytes[0]=2;frame.payload()[0]=3;assertArrayEquals(new byte[]{1},frame.payload());
    }
}
