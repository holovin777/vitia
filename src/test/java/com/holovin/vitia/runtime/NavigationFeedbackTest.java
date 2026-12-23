package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NavigationFeedbackTest {
    @Test void onlyMeasuredTimelyDestinationCountsAsArrival()throws Exception{
        var c=new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
        var r=NavigationFeedback.measure(c,200,false,c.world(),c.to());
        assertEquals(NavigationFeedback.Outcome.ARRIVED,r.outcome());
        assertEquals(r,BridgeCodec.navigationFeedback(BridgeCodec.encode(r)));
        assertTrue(r.matches(c));
        assertEquals(NavigationFeedback.Outcome.INTERRUPTED,NavigationFeedback.measure(c,200,false,c.world(),c.from()).outcome());
        assertEquals(NavigationFeedback.Outcome.INTERRUPTED,NavigationFeedback.measure(c,200,true,c.world(),c.to()).outcome());
        assertEquals(NavigationFeedback.Outcome.EXPIRED,NavigationFeedback.measure(c,2100,false,c.world(),c.to()).outcome());
        var other=new NavigationFeedback(r.protocol(),UUID.randomUUID(),r.id(),r.character(),r.revision(),r.observedAt(),r.outcome());
        assertFalse(other.matches(c));
    }
}
