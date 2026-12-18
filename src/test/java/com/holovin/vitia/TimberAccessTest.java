package com.holovin.vitia;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimberAccessTest {
    @Test void visibleUpperLogWinsBeforeEngineeringTheBlockedBase(){
        var logs=List.of("base","upper");
        var stands=List.of("short route","detour");
        var result=TimberAccess.choose(logs,stands,(log,stand)->true,
                (log,stand)->log.equals("upper")||stand.equals("detour"));
        assertEquals(new TimberAccess.Choice<>("upper","short route"),result);
        assertEquals(List.of("base","upper"),logs);
    }

    @Test void rangeAndSightMustHoldAtTheSameStand(){
        var stands=List.of("far","blocked","other");
        assertNull(TimberAccess.choose(List.of("log"),stands,(l,s)->s.equals("blocked"),(l,s)->s.equals("far")));
        var result=TimberAccess.choose(List.of("log"),stands,(l,s)->!s.equals("far"),(l,s)->!s.equals("blocked"));
        assertEquals("other",result.stand());
        assertNull(TimberAccess.choose(List.of(),stands,(l,s)->true,(l,s)->true));
    }

    @Test void onlyRealEyeReachFromTheSideIsEligible(){
        assertTrue(TimberAccess.withinReach(3,1,0));
        assertTrue(TimberAccess.withinReach(1,4,0));
        assertFalse(TimberAccess.withinReach(2,4,0));
        assertFalse(TimberAccess.withinReach(0,2,0));
        assertFalse(TimberAccess.withinReach(0,1,4));
        assertFalse(TimberAccess.withinReach(1,-2,0));
    }

    @Test void denseOrUnreachableTreesDoNotCauseUnboundedProbes(){
        var huge=IntStream.range(0,1000).boxed().toList();
        var seen=new AtomicInteger();
        assertNull(TimberAccess.choose(huge,huge,(l,s)->true,(l,s)->{seen.incrementAndGet();return false;}));
        assertEquals(TimberAccess.SIGHT_LIMIT,seen.get());
        seen.set(0);
        assertNull(TimberAccess.choose(huge,huge,(l,s)->{seen.incrementAndGet();return false;},(l,s)->true));
        assertEquals(TimberAccess.STAND_LIMIT*TimberAccess.LOG_LIMIT,seen.get());
        assertNull(TimberAccess.choose(huge,huge,(l,s)->l>=TimberAccess.LOG_LIMIT||s>=TimberAccess.STAND_LIMIT,(l,s)->true));
    }
}
