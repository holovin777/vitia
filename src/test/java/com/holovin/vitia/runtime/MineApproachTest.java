package com.holovin.vitia.runtime;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MineApproachTest {
    @Test void approachDescentWorkAndReturnAreReversible(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2,4),4,List.of(3));
        var prefix=List.of(2,3,4);
        for(int origin=0;origin<4;origin++){
            var plan=MineApproach.plan(origin,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b));
            assertEquals(MineApproach.Status.APPROACH_WORK,plan.status());
            assertEquals(origin+1,plan.hop().orElseThrow());
        }
        var back=ExpeditionSafety.search(4,graph::get,n->n==0,n->n);
        assertTrue(back.reachesShelter());
        assertEquals(List.of(3,2,1,0),back.steps());
    }
    @Test void knownPrefixDoesNotPermitJumpOrReturnToMouthFromEnd(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1,3),3,List.of(2),4,List.<Integer>of());
        var prefix=List.of(2,3,4);
        assertEquals(2,MineApproach.plan(1,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b)).hop().orElseThrow());
        assertEquals(3,MineApproach.plan(2,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b)).hop().orElseThrow());
        assertTrue(MineApproach.plan(3,2,prefix,Set.of(4),graph::get,(a,b)->Math.abs(a-b)).hop().isEmpty());
        assertTrue(MineApproach.plan(4,2,prefix,Set.of(),graph::get,(a,b)->Math.abs(a-b)).hop().isEmpty());
    }
    @Test void blockedFirstStairDoesNotAdvertiseAMouthAsWork(){
        var graph=Map.of(0,List.of(1),1,List.of(0,2),2,List.of(1),3,List.<Integer>of());
        var plan=MineApproach.plan(0,2,List.of(2,3),Set.of(),graph::get,(a,b)->Math.abs(a-b));
        assertEquals(MineApproach.Status.NO_VERIFIED_PATH,plan.status());
        assertTrue(plan.hop().isEmpty());
    }
}
