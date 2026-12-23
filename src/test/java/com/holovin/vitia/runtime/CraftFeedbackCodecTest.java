package com.holovin.vitia.runtime;
import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class CraftFeedbackCodecTest {
    @Test void roundTrip()throws Exception{
        var receipt=new CraftFeedback(1,UUID.randomUUID(),UUID.randomUUID(),"vitia",4,100,BreadExecution.Result.VERIFIED);
        var out=new ByteArrayOutputStream();
        BridgeTransport.write(out,BridgeCodec.encode(receipt));
        assertEquals(receipt,BridgeCodec.craftFeedback(BridgeTransport.read(new ByteArrayInputStream(out.toByteArray()))));
        assertEquals(5,BridgeTransport.Kind.NAVIGATION_FEEDBACK.ordinal());
    }
    @Test void rejectsTrailingBytes()throws Exception{
        var r=new CraftFeedback(1,UUID.randomUUID(),UUID.randomUUID(),"vitia",4,100,BreadExecution.Result.UNCERTAIN);
        var f=BridgeCodec.encode(r);
        var invalid=new BridgeTransport.Frame(f.kind(),Arrays.copyOf(f.payload(),f.payload().length+1));
        assertThrows(IOException.class,()->BridgeCodec.craftFeedback(invalid));
    }
}
