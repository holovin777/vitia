package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveBridgeTest {
    @Test void descendingSupportHasAReachableUpperPointWhenTheTorchPointIsTooFar(){
        // Feet at zero, eye at 1.62, one step down, support bottom at -2.
        double bottom=-2-1.62;
        assertTrue(1+Math.pow(bottom+.4,2)>9);
        var heights=new ArrayList<Double>();
        assertTrue(CaveBridge.visible(1,bottom,0,(x,y,z)->{
            assertTrue(x*x+y*y+z*z<=9);
            heights.add(y);
            return true;
        }));
        assertEquals(1,heights.size());
        assertEquals(-2.72,heights.getFirst(),1e-9);
    }

    @Test void adjacentUpLevelAndDownSlotsWorkInAllFourDirections(){
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})
            for(int step=-1;step<=1;step++)
                assertTrue(CaveBridge.visible(d[0],step-1-1.62,d[1],
                        (x,y,z)->x*x+y*y+z*z<=9));
    }

    @Test void aClearPreviewNeverOverridesRealOcclusion(){
        assertTrue(CaveBridge.visible(1,-2.62,0,(x,y,z)->true));
        var rays=new AtomicInteger();
        assertFalse(CaveBridge.visible(1,-2.62,0,(x,y,z)->{
            rays.incrementAndGet();return false;
        }));
        assertEquals(2,rays.get());
        assertFalse(CaveBridge.visible(1,-3.62,0,(x,y,z)->false));
    }

    @Test void unreachableOrInvalidSlotsNeverCastARay(){
        assertFalse(CaveBridge.visible(1,-4.62,0,(x,y,z)->fail("too far")));
        assertFalse(CaveBridge.visible(1,Double.NaN,0,(x,y,z)->fail("invalid")));
    }

    @Test void safeDepartureOrLandingHeadroomIsRequiredInTheCorrectDirection(){
        assertTrue(CaveBridge.onward(0,false,false));
        assertTrue(CaveBridge.onward(1,true,false));
        assertFalse(CaveBridge.onward(1,false,true));
        assertTrue(CaveBridge.onward(-1,false,true));
        assertFalse(CaveBridge.onward(-1,true,false));
        assertFalse(CaveBridge.onward(-2,true,true));
        assertFalse(CaveBridge.onward(2,true,true));
    }

    @Test void directWorkWinsOverConstructionRegardlessOfBridgeDistance(){
        for(String job:List.of("ore","vein","frontier","light","widen"))
            assertEquals(job,CaveBridge.choose(job,"bridge"));
        assertEquals("bridge",CaveBridge.choose(null,"bridge"));
        assertNull(CaveBridge.choose(null,null));
    }

    @Test void cooldownIsSharedAcrossFailedTargetsAndExpiresWithoutSliding(){
        var policy=new CaveBridge();
        policy.failed(1_000);
        assertTrue(policy.available(1_001));
        policy.failed(2_000);
        assertEquals(1,policy.pauses());
        assertFalse(policy.available(2_001));
        policy.failed(6_000);
        assertEquals(1,policy.pauses());
        assertEquals(1,policy.remaining(2_000+CaveBridge.RETRY_MS-1));
        assertTrue(policy.available(2_000+CaveBridge.RETRY_MS));
        assertEquals(0,policy.remaining(2_000+CaveBridge.RETRY_MS));
    }

    @Test void aPhysicalCrossingResetsConsecutiveMisses(){
        var policy=new CaveBridge();
        policy.failed(1_000);
        policy.crossed();
        policy.failed(3_000);
        assertTrue(policy.available(3_001));
        assertEquals(0,policy.pauses());
    }

    @Test void aBridgePauseLeavesScoutingAndMiningAvailable(){
        var policy=new CaveBridge();
        var rest=new SurveyRest();
        policy.failed(1_000);policy.failed(2_000);
        assertFalse(policy.available(2_001));
        assertTrue(rest.canDepart(false,true,2_001));
        assertFalse(rest.canDepart(false,true,2_002));
        assertTrue(rest.canDepart(true,false,2_002));
        assertFalse(policy.available(2_002));
    }
}
